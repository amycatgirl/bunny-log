(ns bunnylog.feed
  (:require [bunnylog.config :as config]
            [bunnylog.media :as media]
            [bunnylog.microcosm :as microcosm]
            [bunnylog.richtext :as richtext]
            [bunnylog.router :as router]
            [bunnylog.ui :as ui]
            [bunnylog.util :as util]
            [clojure.string :as str]
            [goog.string :as gstr]
            [goog.string.format]))

(defonce ^:private previous-cursor (atom nil))

(defn- post-list [] (js/document.getElementById "postlist-wrapper"))

(defn- parse-embed
  "Parses a record's embed union into a renderable map. Unknown embed types
  are ignored (the union is open for future embed kinds)."
  [^js embed]
  (when embed
    (condp = (aget embed "$type")
      (str config/collection "#media")
      {:type :media
       :items (mapv (fn [^js item]
                      (let [^js blob (.-blob item)]
                        {:cid (media/blob-cid blob)
                         :mime (.-mimeType blob)
                         :alt (or (.-alt item) "")}))
                    (array-seq (.-items embed)))}

      (str config/collection "#gallery")
      {:type :gallery
       :uri (.-uri embed)}

      nil)))

(defn- js-facets->clj [^js facets]
  (if (some? facets)
    (into []
          (keep (fn [^js facet]
                  (when-let [^js index (.-index facet)]
                    {"index" {"byteStart" (.-byteStart index)
                              "byteEnd" (.-byteEnd index)}
                     "features" (mapv #(js->clj %)
                                      (array-seq (or (.-features facet) #js [])))})))
          (array-seq facets))
    []))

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
     :embed (parse-embed (.-embed value))
     :facets (js-facets->clj (.-facets value))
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
  "Renders log content into paragraphs. Entries with facets are rendered as rich
  text (and escaped); older entries keep the raw-HTML behaviour."
  ([content] (render-content content nil))
  ([content facets]
   (if (seq facets)
     (richtext/render-html content facets)
     (->> (str/split (or content "") #"\n\n")
          (map (fn [line] (str "<p>" (str/replace line #"\r\n|\n\r|\n" "<br />") "</p>")))
          (str/join "")))))

(defn- render-meta
  [entry likes bluesky-url]
  (let [meta (.createElement js/document "div")]
    (.add (.-classList meta) "meta")

    (let [time (.createElement js/document "time")
          date (js/Date. (:created-at entry))]
      (.setAttribute time "datetime" (:created-at entry))
      (.setAttribute time "title" (gstr/format "Published @ %s at %s"
                                               (ui/format-date date)
                                               (ui/format-time date)))
      (set! (.-textContent time) (ui/format-date-full date))
      (.appendChild meta time))

    (when (and (integer? likes) (not (zero? likes)))
      (.appendChild meta (js/document.createTextNode " · "))
      (let [likes-span (.createElement js/document "span")
            icon (.createElement js/document "span")]
        (.add (.-classList icon) "material-symbols-rounded")
        (.add (.-classList icon) "msr-favorite")
        (.appendChild likes-span icon)
        (.appendChild likes-span (js/document.createTextNode (str likes)))
        (set! (.-style likes-span) "display: inline-flex; align-items: center; gap: 1ch;")
        (.setAttribute likes-span "title" (gstr/format "Liked by %d people on bluesky" likes))
        (.appendChild meta likes-span)))

    (when bluesky-url
      (let [link (.createElement js/document "a")]
        (.setAttribute link "target" "_blank")
        (.setAttribute link "href" bluesky-url)
        (.setAttribute link "title" "Link to post on Bluesky")
        (.setAttribute link "data-size" "32")
        (.add (.-classList link) "button")
        (.add (.-classList link) "icon")
        (.add (.-classList link) "material-symbols-rounded")
        (.add (.-classList link) "msr-open_in_new")
        (.appendChild meta link)))

    meta))

(defn- render-permalink-button [permalink]
  (let [button (.createElement js/document "button")]
    (set! (.-textContent button) "copy permalink")
    (.addEventListener button "click"
                       (fn []
                         (-> (js/navigator.clipboard.writeText permalink)
                             (.then (fn [_] (set! (.-innerHTML button) "copied! ✨"))))))
    button))

(defn- render-embed
  "Renders an entry's embed (attachments grid or gallery card), or nil.

  Blobs are served through the Porxie proxy; images fall back to the direct
  PDS route when the proxy fails. Blobs always belong to the record's repo,
  which today is always the preview DID."
  [embed]
  (case (:type embed)
    :media
    (let [grid (.createElement js/document "div")]
      (.add (.-classList grid) "attachment-grid")
      (doseq [{:keys [cid mime alt]} (:items embed)]
        (let [url (media/blob-url config/default-preview-did cid)]
          (if (str/starts-with? mime "video/")
            (let [video (.createElement js/document "video")]
              (.setAttribute video "src" url)
              (.setAttribute video "controls" "")
              (.setAttribute video "playsinline" "")
              (.setAttribute video "preload" "metadata")
              (.setAttribute video "alt" alt)
              (.appendChild grid video))
            (let [img (.createElement js/document "img")]
              (.setAttribute img "src" url)
              (.setAttribute img "alt" alt)
              (.setAttribute img "loading" "lazy")
              ;; fall back to the PDS route when the proxy cannot serve the
              ;; blob; guard so a failing fallback does not loop
              (.addEventListener img "error"
                                 (fn []
                                   (when-not (.getAttribute img "data-fallback")
                                     (.setAttribute img "data-fallback" "true")
                                     (.setAttribute img "src"
                                                    (media/blob-fallback-url
                                                     config/default-preview-did cid)))))
              (.appendChild grid img)))))
      grid)

    :gallery
    (let [card (.createElement js/document "a")]
      (.add (.-classList card) "gallery-card")
      (.setAttribute card "href" (media/gallery-card-url (:uri embed)))
      (.setAttribute card "target" "_blank")
      (let [icon (.createElement js/document "span")]
        (.add (.-classList icon) "material-symbols-rounded")
        (.add (.-classList icon) "msr-photo_library")
        (.appendChild card icon))
      (.appendChild card (js/document.createTextNode "view gallery on grain"))
      card)

    nil))

(defn- display-log
  "Renders a log entry as an element, without sanitizing its content."
  [entry]
  (when (not= (:type entry) config/collection)
    (throw (js/Error. (str "Invalid record type " (:type entry)))))
  (js/console.info "[APP]" "Rendering log" (:rkey entry))

  (let [log-element (.createElement js/document "article")
        permalink (let [url (js/URL. (.-href js/location))]
                    (.set (.-searchParams url) "log" (:rkey entry))
                    (.toString url))]
    (.add (.-classList log-element) "log")
    (set! (.-innerHTML log-element) (render-content (:content entry) (:facets entry)))
    (.setAttribute log-element "tabIndex" 0)
    (.setAttribute log-element "aria-label" "entry")
    (when-let [embed-element (render-embed (:embed entry))]
      (.appendChild log-element embed-element))

    (-> (if-let [bluesky-post (:bluesky-post entry)]
          (let [parts (util/aturi-parts (:uri bluesky-post))]
            (-> (microcosm/get-backlinks-count (:uri bluesky-post)
                                               "app.bsky.feed.like:subject.uri")
                (.then (fn [likes]
                         {:likes likes
                          :bluesky-url (gstr/format "https://mu.social/profile/%s/post/%s"
                                                    (:identity parts) (:rkey parts))}))))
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
                 (set! (.-innerHTML (post-list)) (gstr/format "<code>Failed to fetch</code>\n<pre class=\"x-bl-error-container\">%s</pre>" (str error)))))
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

(defn display-single!
  "Display a single log entry."
  [rkey]
  (let [page (js/document.getElementById "log-permalink")
        wrapper (.querySelector page ".wrapper")
        title (.querySelector page ".with-holder")]
    (-> (fetch-single-post rkey)
        (.then (fn [entry]
                 (when entry
                   (js/console.info "[APP]" "Displaying single entry" rkey)
                   (ui/replace-placeholder-for! title "log-perma-date"
                                                (js/Date. (:created-at entry)))
                   (-> entry
                       display-log
                       (.then (fn [element]
                                (.replaceChildren wrapper element)
                                (router/navigate "log-permalink")))))))
        (.catch (fn [error]
                  (js/console.error error)
                  (ui/display-error "fetchPreview" (str error)))))))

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
