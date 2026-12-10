(ns bunnylog.typeahead
  (:require [bunnylog.config :as config]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(defn- results-for [element]
  (.querySelector (js/document.getElementById "root")
                  (str ".typeahead-results[data-for='" (.-id element) "']")))

(defn- mention-at-caret
  "Returns {:start :end :query} if `caret` in `text` is inside an @mention."
  [text caret]
  (let [pos (max 0 (min (or caret 0) (count (or text ""))))
        before (subs (or text "") 0 pos)]
    (when-let [[_ query] (re-find #"(?:^|[^\w@])@([a-zA-Z0-9][a-zA-Z0-9.-]*)$" before)]
      {:start (- pos (count query))
       :end pos
       :query query})))

(defn- insert-mention!
  "Replaces the @mention prefix at the caret in `textarea` with `handle`."
  [textarea handle]
  (let [text (or (.-value textarea) "")
        caret (or (.-selectionStart textarea) (count text))]
    (when-let [{:keys [start end]} (mention-at-caret text caret)]
      (let [after (subs text end)
            suffix (if (or (empty? after) (not (re-find #"^\s" after))) " " "")
            inserted (str handle suffix)
            next-caret (+ start (count inserted))]
        (set! (.-value textarea) (str (subs text 0 start) inserted after))
        (when (.-focus textarea)
          (.focus textarea))
        (if (.-setSelectionRange textarea)
          (.setSelectionRange textarea next-caret next-caret)
          (do (set! (.-selectionStart textarea) next-caret)
              (set! (.-selectionEnd textarea) next-caret)))))))

(defn- hide-results! [results]
  (.remove (.-classList results) "show"))

(defn- render-actor [element results ^js actor on-select]
  (let [row (.createElement js/document "div")
        info (.createElement js/document "div")
        name (.createElement js/document "div")
        handle (.createElement js/document "div")]

    (.add (.-classList row) "result")
    (.add (.-classList info) "info")
    (.add (.-classList name) "name")
    (.add (.-classList handle) "handle")

    (if-let [avatar (.-avatar actor)]
      (let [image (.createElement js/document "img")]
        (.setAttribute image "src" avatar)
        (.setAttribute image "alt" "")
        (.appendChild row image))
      (let [placeholder (.createElement js/document "div")]
        (.add (.-classList placeholder) "placeholder")
        (.appendChild row placeholder)))

    (set! (.-textContent name) (or (.-displayName actor) (.-handle actor)))
    (set! (.-textContent handle) (str "@" (.-handle actor)))

    (.appendChild info name)
    (.appendChild info handle)
    (.appendChild row info)

    (.addEventListener row "click"
                       (fn []
                         (on-select element actor)
                         (hide-results! results)))
    row))

(defn- render-results!
  ([element results actors]
   (render-results! element results actors
                    (fn [el ^js actor] (set! (.-value el) (.-handle actor)))))
  ([element results ^js actors on-select]
   (if (zero? (.-length actors))
     (set! (.-innerHTML results) "<div class=\"empty\">no results</div>")
     (let [fragment (.createDocumentFragment js/document)]
       (doseq [actor (array-seq actors)]
         (.appendChild fragment (render-actor element results actor on-select)))
       (.replaceChildren results fragment)
       (when-let [first-row (.-firstElementChild results)]
         (.add (.-classList first-row) "active"))))
   (.add (.-classList results) "show")))

(defn- search-actors!
  ([element results value]
   (search-actors! element results value
                   (fn [el ^js actor] (set! (.-value el) (.-handle actor)))))
  ([element results value on-select]
   (-> (js/fetch (util/make-xrpc "app.bsky.actor.searchActorsTypeahead"
                                 {:q value :limit 3}
                                 config/typeahead-provider))
       (.then (fn [response] (.json response)))
       (.then (fn [^js data]
                (render-results! element results (or (.-actors data) #js []) on-select)))
       (.catch (fn [_])))))

(defn- move-active! [results delta]
  (let [rows (vec (array-seq (.querySelectorAll results ".result")))
        n (count rows)]
    (when (pos? n)
      (let [idx (or (first (keep-indexed (fn [i r]
                                           (when (.contains (.-classList r) "active") i))
                                         rows))
                    0)
            next-idx (mod (+ idx delta) n)]
        (doseq [r rows] (.remove (.-classList r) "active"))
        (.add (.-classList (nth rows next-idx)) "active")))))

(defn- register! [element {:keys [query-fn on-select keyboard?]}]
  (when-let [results (results-for element)]
    (let [timer (atom nil)
          trigger! (fn []
                     (js/clearTimeout @timer)
                     (let [value (query-fn element)]
                       (if (or (nil? value) (< (count value) 2))
                         (hide-results! results)
                         (reset! timer
                                 (js/setTimeout
                                  (fn [] (search-actors! element results value on-select))
                                  200)))))]
      (.addEventListener element "input" trigger!)

      (when keyboard?
        (.addEventListener element "keydown"
                           (fn [^js event]
                             (when (.contains (.-classList results) "show")
                               (case (.-key event)
                                 "Escape" (do (.preventDefault event)
                                              (hide-results! results))
                                 "ArrowDown" (do (.preventDefault event)
                                                 (move-active! results 1))
                                 "ArrowUp" (do (.preventDefault event)
                                               (move-active! results -1))
                                 ("Enter" "Tab")
                                 (when-let [row (or (.querySelector results ".result.active")
                                                    (.querySelector results ".result"))]
                                   (.preventDefault event)
                                   (.dispatchEvent row (js/CustomEvent. "click")))
                                 nil)))))

      (.addEventListener js/document "click"
                         (fn [^js event]
                           (let [target (.-target event)]
                             (when (and (not= target element)
                                        (not (.contains results target)))
                               (hide-results! results)))))

      (.addEventListener element "focus"
                         (fn []
                           (let [value (query-fn element)]
                             (when (and value (>= (count value) 2)
                                        (pos? (.-length (.-innerHTML results))))
                               (.add (.-classList results) "show"))))))))

(defn setup! []
  (doseq [element (array-seq
                   (.querySelectorAll js/document "input[type=\"text\"].with-typeahead"))]
    (register! element
               {:query-fn (fn [el] (str/trim (.-value el)))
                :on-select (fn [el ^js actor] (set! (.-value el) (.-handle actor)))
                :keyboard? false}))
  (doseq [element (array-seq
                   (.querySelectorAll js/document "textarea.with-typeahead"))]
    (register! element
               {:query-fn (fn [el]
                            (:query (mention-at-caret (.-value el) (.-selectionStart el))))
                :on-select (fn [el ^js actor] (insert-mention! el (.-handle actor)))
                :keyboard? true})))
