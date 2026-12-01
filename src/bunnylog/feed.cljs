(ns bunnylog.feed
  (:require [bunnylog.config :as config]
            [bunnylog.microcosm :as microcosm]
            [bunnylog.router :as router]
            [bunnylog.ui :as ui]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(defonce ^:private previous-cursor (atom nil))

(defn- post-list [] (js/document.getElementById "postlist-wrapper"))

(defn- record->entry
  "Converts an atproto repo record into a log entry map."
  [^js record]
  (let [^js value (.-value record)
        ^js bluesky-post (.-blueskyPost value)]
    {:type (aget value "$type")
     :content (.-content value)
     :created-at (.-createdAt value)
     :bluesky-post (when bluesky-post
                     {:uri (.-uri bluesky-post)
                      :cid (.-cid bluesky-post)})
     :rkey (:rkey (util/aturi-parts (.-uri record)))}))

(defn- fetch-posts [cursor]
  (js/console.info "[APP]" "Fetching posts from preview DID" config/default-preview-did)
  (-> (js/fetch (util/make-xrpc "com.atproto.repo.listRecords"
                                {:repo config/default-preview-did
                                 :collection config/collection
                                 :cursor cursor}))
      (.then (fn [response]
               (if (.-ok response)
                 (.json response)
                 (do (js/console.error "[APP]" "failed to fetch latest logs:" (.-statusText response))
                     (ui/display-error "fetchPreviewList" (.-statusText response))
                     nil))))
      (.then (fn [^js data]
               (let [records (.-records data)]
                 (when (some? records)
                   (reset! previous-cursor (.-cursor data))
                   (mapv record->entry (array-seq records))))))))

(defn- render-content
  "Renders the raw log content into paragraphs, without sanitizing it."
  [content]
  (->> (str/split (or content "") #"\n\n")
       (map (fn [line] (str "<p>" (str/replace line #"\r\n|\n\r|\n" "<br />") "</p>")))
       (str/join "")))

(defn- render-meta
  [entry likes bluesky-url]
  (let [meta (.createElement js/document "div")]
    (.add (.-classList meta) "meta")

    (let [time (.createElement js/document "time")]
      (.setAttribute time "datetime" (:created-at entry))
      (set! (.-textContent time) (ui/format-date (js/Date. (:created-at entry))))
      (.appendChild meta time))

    (when (and (integer? likes) (not (zero? likes)))
      (.appendChild meta (js/document.createTextNode " · "))
      (let [likes-span (.createElement js/document "span")]
        (set! (.-textContent likes-span) (str "❤️ " likes))
        (.appendChild meta likes-span)))

    (when bluesky-url
      (.appendChild meta (js/document.createTextNode " · "))
      (let [link (.createElement js/document "a")]
        (.setAttribute link "target" "_blank")
        (.setAttribute link "href" bluesky-url)
        (set! (.-textContent link) "bluesky")
        (.appendChild meta link)))

    meta))

(defn- render-permalink-button [permalink]
  (let [button (.createElement js/document "button")]
    (.add (.-classList button) "show-hover")
    (set! (.-textContent button) "copy permalink")
    (.addEventListener button "click"
                       (fn []
                         (-> (js/navigator.clipboard.writeText permalink)
                             (.then (fn [_] (set! (.-innerHTML button) "copied! ✨"))))))
    button))

(defn- display-log
  "Renders a log entry as an element, without sanitizing its content."
  [entry]
  (when (not= (:type entry) config/collection)
    (throw (js/Error. (str "Invalid record type " (:type entry)))))
  (js/console.info "[APP]" "Rendering log" (:rkey entry))

  (let [log-element (.createElement js/document "div")
        permalink (let [url (js/URL. (.-href js/location))]
                    (.set (.-searchParams url) "log" (:rkey entry))
                    (.toString url))]
    (.add (.-classList log-element) "log")
    (set! (.-innerHTML log-element) (render-content (:content entry)))

    (-> (if-let [bluesky-post (:bluesky-post entry)]
          (let [parts (util/aturi-parts (:uri bluesky-post))]
            (-> (microcosm/get-backlinks-count (:uri bluesky-post)
                                               "app.bsky.feed.like:subject.uri")
                (.then (fn [likes]
                         {:likes likes
                          :bluesky-url (str "https://mu.social/profile/"
                                            (:identity parts) "/post/" (:rkey parts))}))))
          (js/Promise.resolve {:likes nil :bluesky-url nil}))
        (.then (fn [{:keys [likes bluesky-url]}]
                 (.appendChild log-element (render-meta entry likes bluesky-url))
                 (.appendChild log-element (render-permalink-button permalink))
                 log-element)))))

(defn- append-entries! [entries]
  (reduce (fn [promise entry]
            (.then promise
                   (fn [_]
                     (-> (display-log entry)
                         (.then (fn [element]
                                  (.appendChild (post-list) element)))))))
          (js/Promise.resolve nil)
          entries))

(defn fetch-and-display-latest-logs
  ([] (fetch-and-display-latest-logs nil))
  ([cursor]
   (ui/toggle-loading!)
   (js/console.info "[APP]" "Loading latest logs")
   (when-not cursor
     (set! (.-innerHTML (post-list)) ""))

   (-> (fetch-posts cursor)
       (.then append-entries!)
       (.catch (fn [error]
                 (js/console.error "[APP]" "failed to fetch latest logs:" error)
                 (ui/display-error "fetchPreview" (str error))
                 (set! (.-innerHTML (post-list)) "<code>:(</code>")))
       (.finally (fn [] (ui/toggle-loading!))))))

(defn- fetch-single-post [rkey]
  (js/console.info "[APP]" "Fetching" rkey)
  (-> (js/fetch (util/make-xrpc "com.atproto.repo.getRecord"
                                {:repo config/default-preview-did
                                 :collection config/collection
                                 :rkey rkey}))
      (.then (fn [response]
               (if (.-ok response)
                 (-> (.json response)
                     (.then record->entry))
                 (do (js/console.error "[APP]" "failed to fetch log:" (.-statusText response))
                     (ui/display-error "fetchPreviewList" (.-statusText response))
                     (router/navigate "log-preview")
                     nil))))))

(defn handle-permalink!
  "Opens a single log entry when the page has a `?log=` parameter."
  []
  (let [tid (.get (.-searchParams (js/URL. (.-href js/location))) "log")]
    (when (and (some? tid) (util/valid-tid? tid))
      (let [page (js/document.getElementById "log-permalink")
            wrapper (.querySelector page ".wrapper")
            title (.querySelector page ".with-holder")]
        (-> (fetch-single-post tid)
            (.then (fn [entry]
                     (when entry
                       (js/console.info "[APP]" "Opening permalink for" tid)
                       (ui/replace-placeholder-for! title "log-perma-date"
                                                    (js/Date. (:created-at entry)))
                       (-> (display-log entry)
                           (.then (fn [element]
                                    (.replaceChildren wrapper element)
                                    (router/navigate "log-permalink")))))))
            (.catch (fn [error]
                      (js/console.error error)
                      (ui/display-error "fetchPreview" (str error)))))))))

(defn observe-pagination!
  "Loads the next page when the pagination marker enters the viewport."
  []
  (let [observer (js/IntersectionObserver.
                  (fn [entries]
                    (when (pos? (.-intersectionRatio (aget entries 0)))
                      (js/console.debug "[IS]" "Marker is in view, attempting to fetch next items in list")
                      (if-let [cursor @previous-cursor]
                        (fetch-and-display-latest-logs cursor)
                        (js/console.debug "[IS]" "No more items to be loaded."))))
                  #js {:rootMargin "200px"
                       :threshold 0})]
    (.observe observer (js/document.getElementById "postlist--pagination-marker"))))

(defn init!
  "Refreshes the log list whenever the preview page is navigated to."
  []
  (router/define-navigation-hook!
   "log-preview"
   (fn []
     (reset! previous-cursor nil)
     (fetch-and-display-latest-logs))))
