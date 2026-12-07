(ns bunnylog.microcosm
  "Bindings for the Microcosm Constellation API."
  (:require [bunnylog.util :as util]))

(def ^:private constellation-root "https://constellation.microcosm.blue")

(defn- fetch-json [url]
  (-> (js/fetch url)
      (.then (fn [response]
               (if (.-ok response)
                 (.json response)
                 (throw (js/Error. (str "Failed to fetch: " (.-statusText response)))))))))

(defn get-backlinks
  "Gets a list of records that link back to `subject`."
  [subject source options]
  (fetch-json
   (util/make-xrpc "blue.microcosm.links.getBacklinks"
                   (merge options {:subject subject :source source})
                   constellation-root)))

(defn get-backlinks-count
  "Gets the amount of records linking back to `subject`."
  [subject source]
  (-> (fetch-json
       (util/make-xrpc "blue.microcosm.links.getBacklinksCount"
                       {:subject subject :source source}
                       constellation-root))
      (.then (fn [data] (.-total data)))))
