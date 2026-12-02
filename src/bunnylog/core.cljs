(ns bunnylog.core
  (:require [bunnylog.feed :as feed]
            [bunnylog.oauth :as oauth]
            [bunnylog.router :as router]
            [bunnylog.typeahead :as typeahead]
            [bunnylog.ui :as ui]))

(defn- on-ready! []
  (ui/replace-placeholders!)
  (router/init!)
  (typeahead/setup!)
  (oauth/init!)
  (feed/init!)

  (when (.-search js/location)
    (feed/handle-permalink!))

  (feed/fetch-and-display-latest-logs)
  (feed/observe-pagination!))

(defn init! []
  (if (= "loading" (.-readyState js/document))
    (.addEventListener js/document "DOMContentLoaded" on-ready!)
    (on-ready!)))

(defn reload! []
  (js/console.info "[APP]" "Reloaded"))
