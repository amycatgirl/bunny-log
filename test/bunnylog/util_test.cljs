(ns bunnylog.util-test
  (:require [bunnylog.config :as config]
            [bunnylog.test-helpers :as h]
            [bunnylog.util :as util]
            [cljs.test :refer [deftest is testing]]))

(deftest aturi-parts-test
  (testing "parses valid DID-based AT URI"
    (let [uri "at://did:plc:gijpvbkdbr56kazbdjhfvb3d/space.bunniesin.log.entry/3k2y3abcdef22"]
      (is (= {:identity "did:plc:gijpvbkdbr56kazbdjhfvb3d"
              :collection "space.bunniesin.log.entry"
              :rkey "3k2y3abcdef22"}
             (util/aturi-parts uri)))))

  (testing "returns nil fields for invalid URIs"
    (is (= {:identity nil :collection nil :rkey nil}
           (util/aturi-parts "https://bunniesin.space/post/123")))
    (is (= {:identity nil :collection nil :rkey nil}
           (util/aturi-parts "at://did:plc:abc/only-two-parts")))))

(deftest tid-generation-and-validation-test
  (testing "create produces valid 13-char TIDs"
    (let [tid (util/create 1700000000000000 0)]
      (is (= 13 (count tid)))
      (is (true? (util/valid-tid? tid))))
    (let [tid-max-clock (util/create 0 1023)]
      (is (= "22222222222zz" tid-max-clock))
      (is (true? (util/valid-tid? tid-max-clock)))))

  (testing "create validates timestamp and clockid bounds"
    (is (thrown? js/Error (util/create -1 0)))
    (is (thrown? js/Error (util/create 1.5 0)))
    (is (thrown? js/Error (util/create 100 -1)))
    (is (thrown? js/Error (util/create 100 1024))))

  (testing "now generates monotonically increasing TIDs even within same ms"
    (let [tids (repeatedly 20 util/now)]
      (is (every? util/valid-tid? tids))
      (is (= 20 (count (set tids))))
      ;; base32-sortable lexicographical order
      (is (= tids (sort tids)))))

  (testing "valid-tid? rejects malformed TIDs"
    (is (false? (util/valid-tid? "")))
    (is (false? (util/valid-tid? "222222222222")))
    (is (false? (util/valid-tid? "22222222222222")))
    ;; high bit must be 0, so first char cannot be > 'j'
    (is (false? (util/valid-tid? "k222222222222")))
    ;; '0', '1', '8', '9' are not in s32-chars
    (is (false? (util/valid-tid? "2222222222220")))
    (is (false? (util/valid-tid? "2222222222221")))
    (is (false? (util/valid-tid? "2222222222228")))))

(deftest make-xrpc-test
  (testing "builds XRPC URL against default preview PDS and skips nil/empty params"
    (let [url (util/make-xrpc "com.atproto.repo.listRecords"
                              {:repo "did:plc:abc"
                               :collection config/collection
                               :cursor nil
                               :empty ""
                               :limit 50})]
      (is (= (str config/default-preview-pds
                  "/xrpc/com.atproto.repo.listRecords"
                  "?repo=did%3Aplc%3Aabc"
                  "&collection=space.bunniesin.log.entry"
                  "&limit=50")
             url))))

  (testing "uses explicit appview when provided"
    (let [url (util/make-xrpc "blue.microcosm.links.getBacklinksCount"
                              {:subject "at://did:plc:abc/app.bsky.feed.post/123"
                               :source "app.bsky.feed.like:subject.uri"}
                              "https://constellation.microcosm.blue")]
      (is (clojure.string/starts-with?
           url
           "https://constellation.microcosm.blue/xrpc/blue.microcosm.links.getBacklinksCount?")))))

(deftest grapheme-segments-test
  (testing "counts grapheme clusters accurately for emoji and combining marks"
    (is (= ["a" "b" "c"] (util/grapheme-segments "abc")))
    ;; ZWJ sequence is 1 grapheme cluster
    (is (= 1 (count (util/grapheme-segments "👩‍👩‍👧‍👦"))))
    ;; Combining acute accent + e is 1 grapheme cluster
    (is (= 1 (count (util/grapheme-segments "e\u0301"))))
    (is (= 3 (count (util/grapheme-segments "🐇📜✨"))))))

(deftest strip-html-test
  (testing "extracts text content from HTML"
    (h/with-dom! (h/make-element "main" {:id "root"})
      (fn [_]
        (is (= "hello world" (util/strip-html "<p>hello <b>world</b></p>")))
        (is (= "" (util/strip-html "")))))))
