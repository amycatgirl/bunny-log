(ns bunnylog.typeahead
  (:require [bunnylog.config :as config]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(defn- results-for [element]
  (.querySelector (js/document.getElementById "root")
                  (str ".typeahead-results[data-for='" (.-id element) "']")))

(defn- render-actor [element results ^js actor]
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
                         (set! (.-value element) (.-handle actor))
                         (.remove (.-classList results) "show")))
    row))

(defn- render-results! [element results ^js actors]
  (if (zero? (.-length actors))
    (set! (.-innerHTML results) "<div class=\"empty\">no results</div>")
    (let [fragment (.createDocumentFragment js/document)]
      (doseq [actor (array-seq actors)]
        (.appendChild fragment (render-actor element results actor)))
      (.replaceChildren results fragment)))
  (.add (.-classList results) "show"))

(defn- search-actors! [element results value]
  (-> (js/fetch (util/make-xrpc "app.bsky.actor.searchActorsTypeahead"
                                {:q value :limit 3}
                                config/typeahead-provider))
      (.then (fn [response] (.json response)))
      (.then (fn [^js data] (render-results! element results (or (.-actors data) #js []))))
      (.catch (fn [_]))))

(defn- register! [element]
  (when-let [results (results-for element)]
    (let [timer (atom nil)]
      (.addEventListener element "input"
                         (fn []
                           (js/clearTimeout @timer)
                           (let [value (str/trim (.-value element))]
                             (if (< (count value) 2)
                               (.remove (.-classList results) "show")
                               (reset! timer
                                       (js/setTimeout
                                        (fn [] (search-actors! element results value))
                                        200))))))

      (.addEventListener js/document "click"
                         (fn [event]
                           (when-not (.closest (.-target event) ".search-wrap")
                             (.remove (.-classList results) "show"))))

      (.addEventListener element "focus"
                         (fn []
                           (when (pos? (.-length (.-innerHTML results)))
                             (.add (.-classList results) "show")))))))

(defn setup! []
  (doseq [element (array-seq
                   (.querySelectorAll js/document "input[type=\"text\"].with-typeahead"))]
    (register! element)))
