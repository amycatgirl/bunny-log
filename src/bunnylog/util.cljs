(ns bunnylog.util
  (:require [bunnylog.config :as config]))

;; sloppy regex for matching atproto uri, they aren't compliant with rfc-3986
;; identity may be a did (did:plc:...) or a handle (alice.example.com)
(def ^:private re-aturi
  #"^at://(?<identity>[A-Za-z0-9._:-]+)/(?<collection>.+)/(?<rkey>.+)")

(defn aturi-parts
  "Splits an AT URI into its identity, collection and record key."
  [uri]
  (if-let [match (.exec re-aturi uri)]
    (let [^js groups (.-groups match)]
      {:identity (.-identity groups)
       :collection (.-collection groups)
       :rkey (.-rkey groups)})
    {:identity nil :collection nil :rkey nil}))

;; TID generation, adapted from @atcute/tid

(def ^:private s32-chars "234567abcdefghijklmnopqrstuvwxyz")
(def ^:private tid-pattern
  #"^[234567abcdefghij][234567abcdefghijklmnopqrstuvwxyz]{12}$")

(defonce ^:private last-timestamp (atom 0))
(defonce ^:private last-current-time (atom 0))

(defn- s32-encode [i]
  (loop [i i
         s ""]
    (if (zero? i)
      s
      (recur (quot i 32)
             (str (.charAt s32-chars (mod i 32)) s)))))

(defn- random [max]
  (js/Math.floor (* (js/Math.random) max)))

(defn create-raw
  "Creates a TID from a timestamp and clock id, without validation."
  [timestamp clockid]
  (str (.padStart (s32-encode timestamp) 11 "2")
       (.charAt s32-chars (bit-shift-right clockid 5))
       (.charAt s32-chars (bit-and clockid 31))))

(defn create
  "Creates a TID from a timestamp and clock id."
  [timestamp clockid]
  (when (or (neg? timestamp) (not (js/Number.isSafeInteger timestamp)))
    (throw (js/Error. "invalid timestamp")))
  (when (or (neg? clockid) (> clockid 1023))
    (throw (js/Error. "invalid clockid")))
  (create-raw timestamp clockid))

(defn now
  "Returns a TID based on the current time."
  []
  (let [current-time (* (js/Date.now) 1000)
        timestamp (if (= current-time @last-current-time)
                    ;; same time; increment to avoid collisions
                    (inc @last-timestamp)
                    ;; time changed
                    (do (reset! last-current-time current-time)
                        current-time))]
    (reset! last-timestamp timestamp)
    (create-raw timestamp (random 1024))))

(defn valid-tid? [tid]
  (and (= 13 (count tid))
       (some? (re-matches tid-pattern tid))))

(defn make-xrpc
  "Builds an XRPC URL for the given NSID and query parameters."
  ([nsid params] (make-xrpc nsid params config/default-preview-pds))
  ([nsid params appview]
   (let [url (js/URL. (str appview "/xrpc/" nsid))]
     (doseq [[key value] params
             :when (and (some? value) (not= "" value))]
       (.set (.-searchParams url) (name key) (str value)))
     (.toString url))))

(defn grapheme-segments
  "Splits a string into grapheme clusters using Intl.Segmenter."
  ([string] (grapheme-segments string "en"))
  ([string lang]
   (let [segmenter (js/Intl.Segmenter. lang #js {:granularity "grapheme"})]
     (mapv #(.-segment %) (js/Array.from (.segment segmenter string))))))

(defn strip-html
  "Returns the text content of an HTML snippet."
  [html]
  (let [tmp (.-body (.createHTMLDocument (.-implementation js/document) "New"))]
    (set! (.-innerHTML tmp) html)
    (or (.-textContent tmp) (.-innerText tmp) "")))
