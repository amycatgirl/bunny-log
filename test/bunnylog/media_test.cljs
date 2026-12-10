(ns bunnylog.media-test
  (:require [bunnylog.config :as config]
            [bunnylog.media :as media]
            [cljs.test :refer [deftest is testing]]))

(def ^:private make-file
  (fn [mime size]
    #js {:name (str mime "-" size ".bin") :type mime :size size}))

(deftest validate-file-test
  (testing "accepts images and videos within the size cap"
    (is (nil? (media/validate-file (make-file "image/jpeg" 1024))))
    (is (nil? (media/validate-file (make-file "video/mp4" 1024))))
    (is (nil? (media/validate-file (make-file "image/webp" media/max-blob-size)))))

  (testing "rejects files without a usable type"
    (is (re-find #"no detectable type" (media/validate-file (make-file "" 1024))))
    (is (re-find #"octet-stream" (media/validate-file (make-file "application/octet-stream" 1024)))))

  (testing "rejects unsupported types and oversized files"
    (is (re-find #"unsupported type" (media/validate-file (make-file "text/plain" 1024))))
    (is (re-find #"larger than" (media/validate-file (make-file "image/png" (inc media/max-blob-size)))))))

(deftest parse-gallery-input-test
  (testing "converts grain.social profile URLs to at-uris"
    (is (= "at://did:plc:x/social.grain.gallery/3k1"
           (media/parse-gallery-input
            "https://grain.social/profile/did:plc:x/gallery/3k1"))))

  (testing "accepts at-uris pointing at the gallery collection"
    (is (= "at://did:plc:x/social.grain.gallery/3k1"
           (media/parse-gallery-input "at://did:plc:x/social.grain.gallery/3k1")))
    (is (nil? (media/parse-gallery-input
               (str "at://did:plc:x/" config/collection "/3k2y3abcdef22")))))

  (testing "rejects anything that is not a gallery"
    (is (nil? (media/parse-gallery-input nil)))
    (is (nil? (media/parse-gallery-input "")))
    (is (nil? (media/parse-gallery-input "https://example.com/gallery/3k1")))
    (is (nil? (media/parse-gallery-input "https://grain.social/profile/did:plc:x/album/3k1")))))

(deftest gallery-card-url-test
  (testing "turns gallery at-uris back into grain.social profile URLs"
    (is (= "https://grain.social/profile/did:plc:x/gallery/3k1"
           (media/gallery-card-url "at://did:plc:x/social.grain.gallery/3k1")))))

(deftest blob-url-test
  (testing "serves blobs through the Porxie proxy with a PDS fallback"
    (is (= "https://porxie.dollware.net/did:plc:x/bafk123"
           (media/blob-url "did:plc:x" "bafk123")))
    (is (= "https://eurosky.social/xrpc/com.atproto.sync.getBlob?did=did%3Aplc%3Ax&cid=bafk123"
           (media/blob-fallback-url "did:plc:x" "bafk123")))))

(deftest embed-builders-test
  (testing "builds embed unions as plain JS objects"
    (let [^js blob-ref #js {"$type" "blob"}
          ^js item (media/attachment->record blob-ref)
          ^js media-embed (media/media-embed [item])
          ^js gallery-embed (media/gallery-embed "at://did:plc:x/social.grain.gallery/3k1")]
      (is (= (str config/collection "#mediaItem") (aget item "$type")))
      (is (identical? blob-ref (aget item "blob")))
      (is (= (str config/collection "#media") (aget media-embed "$type")))
      (is (identical? item (aget (aget media-embed "items") 0)))
      (is (= (str config/collection "#gallery") (aget gallery-embed "$type")))
      (is (= "at://did:plc:x/social.grain.gallery/3k1" (aget gallery-embed "uri"))))))
