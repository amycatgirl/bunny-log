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
  (if-let [permalink-rkey (some-> js/location
                                  .-search
                                  js/URLSearchParams.
                                  (.get "log"))]
    (feed/display-single! permalink-rkey)
    (feed/fetch-and-display-latest-logs))
  (feed/observe-pagination!))

(defn init! []
  (if (= "loading" (.-readyState js/document))
    (.addEventListener js/document "DOMContentLoaded" on-ready!)
    (on-ready!)))

(defn reload! []
  (js/console.info "[APP]" "Reloaded"))
