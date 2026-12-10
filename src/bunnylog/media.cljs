(ns bunnylog.media
  (:require [bunnylog.config :as config]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(def max-attachments 10)
;; keep below both the PDS blob upload limit and Porxie's blob size cap
(def max-blob-size 52428800)
(def grain-collection "social.grain.gallery")

;; ---------------------------------------------------------------------------
;; validation
;; ---------------------------------------------------------------------------

(defn validate-file
  "Returns an error message when `file` cannot be uploaded, nil otherwise.

  Browsers derive File.type from the file extension, so a missing type or a
  generic application/octet-stream cannot be trusted to be servable."
  [^js file]
  (let [mime (.-type file)]
    (cond
      (str/blank? mime)
      "has no detectable type (unknown file extension)"

      (= mime "application/octet-stream")
      "has a generic application/octet-stream type"

      (not (or (str/starts-with? mime "image/")
               (str/starts-with? mime "video/")))
      (str "has unsupported type " mime)

      (> (.-size file) max-blob-size)
      (str "is larger than " (quot max-blob-size 1048576) " MiB"))))

;; ---------------------------------------------------------------------------
;; record building (write side)
;; ---------------------------------------------------------------------------

(defn attachment->record
  "Builds a #mediaItem record from an uploaded blob reference. The blob ref
  must stay an opaque JS object so lex can encode it as CBOR."
  [^js blob-ref]
  #js {"$type" (str config/collection "#mediaItem")
       "blob" blob-ref})

(defn media-embed [items]
  #js {"$type" (str config/collection "#media")
       "items" (into-array items)})

(defn gallery-embed [aturi]
  #js {"$type" (str config/collection "#gallery")
       "uri" aturi})

;; ---------------------------------------------------------------------------
;; gallery input
;; ---------------------------------------------------------------------------

(def ^:private re-grain-gallery
  #"^https?://grain\.social/profile/([^/?#]+)/gallery/([^/?#]+)$")

(defn parse-gallery-input
  "Normalizes a grain.gallery profile URL or an at-uri into an at-uri for the
  gallery record. Returns nil when the input is blank or not a gallery."
  [input]
  (let [s (str/trim (or input ""))]
    (cond
      (str/blank? s) nil

      (str/starts-with? s "at://")
      (let [parts (util/aturi-parts s)]
        (when (and (:identity parts)
                   (:rkey parts)
                   (= grain-collection (:collection parts)))
          s))

      :else
      (when-let [[_ repo rkey] (re-matches re-grain-gallery s)]
        (str "at://" repo "/" grain-collection "/" rkey)))))

(defn gallery-card-url
  "Turns a gallery at-uri back into its grain.social profile URL."
  [aturi]
  (let [{:keys [identity rkey]} (util/aturi-parts aturi)]
    (when (and identity rkey)
      (str "https://grain.social/profile/" identity "/gallery/" rkey))))

;; ---------------------------------------------------------------------------
;; blob urls (read side)
;; ---------------------------------------------------------------------------

(defn blob-url
  "Public URL for a blob owned by `did`, served through the Porxie proxy."
  [did cid]
  (str config/blob-proxy "/" did "/" cid))

(defn blob-fallback-url
  "Direct PDS route used as an image fallback when the proxy is unavailable."
  [did cid]
  (util/make-xrpc "com.atproto.sync.getBlob" {:did did :cid cid}))

(defn blob-cid
  "Extracts the CID string from a blob map as returned by listRecords."
  [^js blob]
  (let [^js ref (.-ref blob)]
    (or (.-$link ref) (.-cid ref))))

;; ---------------------------------------------------------------------------
;; composer previews
;; ---------------------------------------------------------------------------

(defn render-composer-previews!
  "Fills `container` with object-URL previews for the selected `files`."
  [container files]
  (.replaceChildren container)
  (doseq [^js file files]
    (let [url (js/URL.createObjectURL file)
          preview (.createElement js/document (if (str/starts-with? (.-type file) "video/")
                                                "video"
                                                "img"))]
      (.add (.-classList preview) "attachment-preview")
      (set! (.-src preview) url)
      (when (= (.-tagName preview) "VIDEO")
        (.setAttribute preview "muted" "")
        (.setAttribute preview "preload" "metadata"))
      (.appendChild container preview))))
