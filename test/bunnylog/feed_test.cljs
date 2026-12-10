(ns bunnylog.feed-test
  (:require [bunnylog.config :as config]
            [bunnylog.feed :as feed]
            [bunnylog.test-helpers :as h]
            [cljs.test :refer [async deftest is testing]]))

(deftest record->entry-test
  (testing "converts an ATProto record with optional blueskyPost strongRef"
    (let [rec #js {:uri (str "at://did:plc:abc/" config/collection "/3k2y3abcdef22")
                   :value #js {"$type" config/collection
                               :content "hello\n\nworld"
                               :createdAt "2026-06-01T12:00:00Z"
                               :blueskyPost #js {:uri "at://did:plc:abc/app.bsky.feed.post/3k2y3abcdef22"
                                                 :cid "bafy123"}}}]
      (is (= {:type config/collection
              :content "hello\n\nworld"
              :created-at "2026-06-01T12:00:00Z"
              :bluesky-post {:uri "at://did:plc:abc/app.bsky.feed.post/3k2y3abcdef22"
                             :cid "bafy123"}
              :embed nil
              :facets []
              :rkey "3k2y3abcdef22"}
             (#'feed/record->entry rec)))))

  (testing "handles records without blueskyPost"
    (let [rec #js {:uri (str "at://did:plc:abc/" config/collection "/3k2y3abcdef22")
                   :value #js {"$type" config/collection
                               :content "solo"
                               :createdAt "2026-06-01T12:00:00Z"}}]
      (is (nil? (:bluesky-post (#'feed/record->entry rec))))))

  (testing "parses a #media embed into items with blob cid, mime and alt"
    (let [rec #js {:uri (str "at://did:plc:abc/" config/collection "/3k2y3abcdef22")
                   :value #js {"$type" config/collection
                               :content "pic"
                               :createdAt "2026-06-01T12:00:00Z"
                               :embed #js {"$type" (str config/collection "#media")
                                           :items #js [#js {"blob" #js {"$type" "blob"
                                                                        "ref" #js {"$link" "bafkpic"}
                                                                        "mimeType" "image/jpeg"
                                                                        "size" 123}
                                                            "alt" "a bunny"}
                                                       #js {"blob" #js {"$type" "blob"
                                                                        "ref" #js {"$link" "bafkvid"}
                                                                        "mimeType" "video/mp4"
                                                                        "size" 456}}]}}}]
      (is (= {:type :media
              :items [{:cid "bafkpic" :mime "image/jpeg" :alt "a bunny"}
                      {:cid "bafkvid" :mime "video/mp4" :alt ""}]}
             (:embed (#'feed/record->entry rec))))))

  (testing "parses a #gallery embed and ignores unknown embed types"
    (let [gallery #js {:uri (str "at://did:plc:abc/" config/collection "/3k2y3abcdef22")
                       :value #js {"$type" config/collection
                                   :content "gal"
                                   :createdAt "2026-06-01T12:00:00Z"
                                   :embed #js {"$type" (str config/collection "#gallery")
                                               "uri" "at://did:plc:x/social.grain.gallery/3k1"}}}
          unknown #js {:uri (str "at://did:plc:abc/" config/collection "/3k2y3abcdef22")
                       :value #js {"$type" config/collection
                                   :content "x"
                                   :createdAt "2026-06-01T12:00:00Z"
                                   :embed #js {"$type" "space.bunniesin.log.entry#future"}}}]
      (is (= {:type :gallery :uri "at://did:plc:x/social.grain.gallery/3k1"}
             (:embed (#'feed/record->entry gallery))))
      (is (nil? (:embed (#'feed/record->entry unknown)))))))

(deftest render-content-test
  (testing "splits double newlines into paragraphs and single newlines into <br /> without sanitizing"
    (is (= "<p>first<br />line</p><p>second <em>html</em></p>"
           (#'feed/render-content "first\nline\n\nsecond <em>html</em>")))
    (is (= "<p>crlf<br />line</p>"
           (#'feed/render-content "crlf\r\nline")))
    (is (= "<p></p>" (#'feed/render-content nil)))))

(deftest render-rich-content-test
  (testing "reads facets from a record and renders them as rich text"
    (let [rec #js {:uri (str "at://did:plc:abc/" config/collection "/3k2y3abcdef22")
                   :value #js {"$type" config/collection
                               :content "**bold**"
                               :createdAt "2026-06-01T12:00:00Z"
                               :facets #js [#js {:index #js {:byteStart 2 :byteEnd 6}
                                                 :features #js [#js {"$type" "social.parfait.richtext.facet#bold"}]}]}}
          entry (#'feed/record->entry rec)]
      (is (= [{"index" {"byteStart" 2 "byteEnd" 6}
               "features" [{"$type" "social.parfait.richtext.facet#bold"}]}]
             (:facets entry)))
      (is (= "<p><strong>bold</strong></p>"
             (#'feed/render-content (:content entry) (:facets entry)))))))

(deftest display-log-test
  (testing "rejects records whose $type does not match config/collection"
    (h/with-dom! (h/make-element "main" {:id "root"})
      (fn [_]
        (h/with-mock-location! {:href "https://log.bunniesin.space/"}
          (fn [_]
            (is (thrown-with-msg?
                 js/Error
                 #"Invalid record type"
                 (#'feed/display-log {:type config/legacy-collection
                                      :content "old"
                                      :created-at "2026-01-01T00:00:00Z"
                                      :rkey "3k1"}))))))))

  (testing "renders log element with Microcosm like count and mu.social link"
    (async done
           (h/with-dom-async! (h/make-element "main" {:id "root"})
             (fn [_]
               (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
                 (fn [_]
                   (h/with-mock-fetch!
                     (fn [_url _] (h/json-response {:total 7}))
                     (fn [_calls]
                       (let [display-log #'feed/display-log]
                         (-> (display-log
                              {:type config/collection
                               :content "crossposted entry"
                               :created-at "2026-06-01T12:00:00Z"
                               :bluesky-post {:uri "at://did:plc:abc/app.bsky.feed.post/3k2y3abcdef22"
                                              :cid "bafy123"}
                               :rkey "3k2y3abcdef22"})
                             (.then (fn [el]
                                      (is (.contains (.-classList el) "log"))
                                      (is (= "<p>crossposted entry</p>" (.-innerHTML el)))
                                      (let [meta (.querySelector el ".meta")
                                            link (.querySelector meta "a")
                                            likes-icon (.querySelector meta ".msr-favorite")]
                                        (is (some? meta))
                                        (is (some? likes-icon))
                                        (is (= "Liked by 7 people on bluesky"
                                               (.getAttribute (.-parentNode likes-icon) "title")))
                                        (is (= "https://mu.social/profile/did:plc:abc/post/3k2y3abcdef22"
                                               (.getAttribute link "href"))))))
                             (.finally done))))))))))))

(deftest display-log-embed-test
  (testing "renders a #media embed as an attachment grid served via the blob proxy"
    (async done
           (h/with-dom-async! (h/make-element "main" {:id "root"})
             (fn [_]
               (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
                 (fn [_]
                   (let [display-log #'feed/display-log]
                     (-> (display-log
                          {:type config/collection
                           :content "with picture"
                           :created-at "2026-06-01T12:00:00Z"
                           :embed {:type :media
                                   :items [{:cid "bafkpic"
                                            :mime "image/jpeg"
                                            :alt "a bunny"}]}
                           :rkey "3k2y3abcdef22"})
                         (.then (fn [el]
                                  (let [grid (.querySelector el ".attachment-grid")
                                        img (.querySelector grid "img")]
                                    (is (some? grid))
                                    (is (= "https://porxie.dollware.net/did:plc:gijpvbkdbr56kazbdjhfvb3d/bafkpic"
                                           (.getAttribute img "src")))
                                    (is (= "a bunny" (.getAttribute img "alt"))))))
                         (.finally done))))))))))

(testing "renders a #gallery embed as a grain.social link card"
  (async done
         (h/with-dom-async! (h/make-element "main" {:id "root"})
           (fn [_]
             (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
               (fn [_]
                 (let [display-log #'feed/display-log]
                   (-> (display-log
                        {:type config/collection
                         :content "with gallery"
                         :created-at "2026-06-01T12:00:00Z"
                         :embed {:type :gallery
                                 :uri "at://did:plc:x/social.grain.gallery/3k1"}
                         :rkey "3k2y3abcdef22"})
                       (.then (fn [el]
                                (let [card (.querySelector el ".gallery-card")]
                                  (is (some? card))
                                  (is (= "https://grain.social/profile/did:plc:x/gallery/3k1"
                                         (.getAttribute card "href"))))))
                       (.finally done)))))))))

(deftest fetch-and-display-latest-logs-test
  (testing "fetches preview records and appends them to #postlist-wrapper"
    (async done
           (let [root (h/make-element "main" {:id "root"})
                 loader (h/make-element "span" {:id "loader" :class "hidden"})
                 wrapper (h/make-element "div" {:id "postlist-wrapper"})]
             (.appendChild root loader)
             (.appendChild root wrapper)
             (h/with-dom-async! root
               (fn [_]
                 (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
                   (fn [_]
                     (h/with-mock-fetch!
                       (fn [_url _]
                         (h/json-response
                          {:records [{:uri (str "at://did:plc:abc/" config/collection "/3k11111111111")
                                      :value {:$type config/collection
                                              :content "hello feed"
                                              :createdAt "2026-06-01T12:00:00Z"}}]}))
                       (fn [_]
                         (-> (feed/fetch-and-display-latest-logs)
                             (.then (fn [_]
                                      (is (= 1 (.-length (.-children wrapper))))
                                      (is (= "<p>hello feed</p>"
                                             (.-innerHTML (aget (.-children wrapper) 0))))
                                ;; toggle-loading! ran twice (start & finally), returning to hidden
                                      (is (.contains (.-classList loader) "hidden"))))
                             (.finally done))))))))))))
