(ns bunnylog.lexicon-and-oauth-test
  (:require [bunnylog.config :as config]
            [bunnylog.oauth :as oauth]
            [bunnylog.test-helpers :as h]
            [bunnylog.util :as util]
            [cljs.test :refer [async deftest is testing]]
            [clojure.string :as str]))

(def ^:private fs (js/require "node:fs"))
(def ^:private path (js/require "node:path"))

(defn- read-json [rel-path]
  (let [full (.resolve path "." rel-path)]
    (js/JSON.parse (.readFileSync fs full "utf8"))))

(deftest oauth-scope-parity-test
  (testing "oauth-scopes in oauth.cljs matches oauth-client-metadata.json"
    (let [metadata (read-json "oauth-client-metadata.json")
          meta-scopes (set (str/split (.-scope metadata) #"\s+"))
          code-scopes (set (str/split oauth/oauth-scopes #"\s+"))]
      (is (= meta-scopes code-scopes))
      (is (contains? code-scopes "atproto"))
      (is (contains? code-scopes (str "repo:" config/collection "?action=create")))
      (is (contains? code-scopes (str "repo:" config/legacy-collection "?action=delete")))
      (is (contains? code-scopes "repo:app.bsky.feed.post?action=create"))
      (is (contains? code-scopes "blob:*/*")))))

(deftest oauth-client-metadata-invariants-test
  (testing "oauth-client-metadata.json satisfies ATProto OAuth public client requirements"
    (let [metadata (read-json "oauth-client-metadata.json")]
      (is (true? (.-dpop_bound_access_tokens metadata)))
      (is (= "none" (.-token_endpoint_auth_method metadata)))
      (is (= #{"authorization_code" "refresh_token"}
             (set (array-seq (.-grant_types metadata)))))
      (is (= #{"code"} (set (array-seq (.-response_types metadata)))))
      (is (str/starts-with? (.-client_id metadata) "https://"))
      (is (every? #(str/starts-with? % "https://")
                  (array-seq (.-redirect_uris metadata)))))))

(deftest oauth-client-id-synthesis-test
  (testing "synthesizes loopback client_id on localhost and 127.0.0.1"
    (h/with-mock-location! {:origin "http://localhost:8000"
                            :host "localhost:8000"
                            :hostname "localhost"}
      (fn [_]
        (let [cid (#'oauth/client-id)
              url (js/URL. cid)]
          (is (= "http://localhost/" (str (.-origin url) "/")))
          (is (= "http://127.0.0.1:8000/" (.get (.-searchParams url) "redirect_uri")))
          (is (= oauth/oauth-scopes (.get (.-searchParams url) "scope")))))))

  (testing "uses origin metadata URL in production"
    (h/with-mock-location! {:origin "https://log.bunniesin.space"
                            :host "log.bunniesin.space"
                            :hostname "log.bunniesin.space"}
      (fn [_]
        (is (= "https://log.bunniesin.space/oauth-client-metadata.json"
               (#'oauth/client-id)))))))

(deftest lexicon-schema-and-record-shape-test
  (testing "lexicons/space/bunniesin/log/entry.json matches config and required fields"
    (let [lex (read-json "lexicons/space/bunniesin/log/entry.json")
          main-def (.-main (.-defs lex))
          record-def (.-record main-def)
          props (.-properties record-def)]
      (is (= 1 (.-lexicon lex)))
      (is (= config/collection (.-id lex)))
      (is (= "tid" (.-key main-def)))
      (is (= "record" (.-type main-def)))
      (is (= #{"content" "createdAt"} (set (array-seq (.-required record-def)))))
      (is (= "string" (.-type (.-content props))))
      (is (= "datetime" (.-format (.-createdAt props))))
      (is (= "com.atproto.repo.strongRef" (.-ref (.-blueskyPost props))))
      (is (= "array" (.-type (.-facets props))))
      (is (= "space.bunniesin.richtext.facet" (.-ref (.-items (.-facets props)))))
      (let [embed (.-embed props)
            defs (.-defs lex)]
        (is (= "union" (.-type embed)))
        (is (= ["#media" "#gallery"] (array-seq (.-refs embed))))
        (let [media (.-media defs)
              media-item (.-mediaItem defs)
              gallery (.-gallery defs)]
          (is (= "#mediaItem" (.-ref (.-items (.-items (.-properties media))))))
          (is (= 1 (.-minLength (.-items (.-properties media)))))
          (is (= 10 (.-maxLength (.-items (.-properties media)))))
          (is (= ["blob"] (array-seq (.-required media-item))))
          (is (= 52428800 (.-maxSize (.-blob (.-properties media-item)))))
          (is (= #{"image/*" "video/*"} (set (array-seq (.-accept (.-blob (.-properties media-item)))))))
          (is (= "at-uri" (.-format (.-uri (.-properties gallery))))))))))

(deftest create-log-record-test
  (testing "create-log-record! produces a valid space.bunniesin.log.entry record"
    (async done
           (let [mock-client (h/make-mock-client "did:plc:gijpvbkdbr56kazbdjhfvb3d")
                 tid (util/now)
                 create-log-record! #'oauth/create-log-record!]
             (reset! oauth/client mock-client)
             (-> (create-log-record! "hello world" tid nil nil)
                 (.then (fn [_]
                          (let [calls (:createRecord @(.-calls mock-client))
                                call (first calls)
                                rec (:record call)]
                            (is (= 1 (count calls)))
                            (is (= "did:plc:gijpvbkdbr56kazbdjhfvb3d" (:repo call)))
                            (is (= tid (:rkey call)))
                            (is (not (contains? call :validate)))
                            (is (= config/collection (:$type rec)))
                            (is (= "hello world" (:content rec)))
                            (is (some? (:createdAt rec)))
                            (is (not (contains? rec :blueskyPost)))
                            (is (not (contains? rec :embed))))))
                 (.finally (fn []
                             (reset! oauth/client nil)
                             (done))))))))

(deftest create-log-record-embed-identity-test
  (testing "create-log-record! passes the embed through as an opaque JS object"
    (async done
           (let [mock-client (h/make-mock-client "did:plc:gijpvbkdbr56kazbdjhfvb3d")
                 tid (util/now)
                 create-log-record! #'oauth/create-log-record!
                 embed #js {"$type" (str config/collection "#media")}]
             (reset! oauth/client mock-client)
             (-> (create-log-record! "with media" tid nil embed)
                 (.then (fn [_]
                          (let [call (first (:createRecord @(.-calls mock-client)))]
                            ;; identity, not a copy: the blob-bearing embed
                            ;; must not be round-tripped through js->clj
                            (is (identical? embed (aget (:raw-record call) "embed"))))))
                 (.finally (fn []
                             (reset! oauth/client nil)
                             (done))))))))

(deftest create-log-record-with-facets-test
  (testing "stores rich text facets on the new lexicon record"
    (async done
           (let [mock-client (h/make-mock-client "did:plc:gijpvbkdbr56kazbdjhfvb3d")
                 tid (util/now)
                 facets [{"index" {"byteStart" 0 "byteEnd" 4}
                          "features" [{"$type" "social.parfait.richtext.facet#bold"}]}]
                 create-log-record! #'oauth/create-log-record!]
             (reset! oauth/client mock-client)
             (-> (create-log-record! "**bold**" tid nil nil facets)
                 (.then (fn [_]
                          (let [rec (:record (first (:createRecord @(.-calls mock-client))))]
                            (is (= [{:index {:byteStart 0 :byteEnd 4}
                                     :features [{:$type "social.parfait.richtext.facet#bold"}]}]
                                   (:facets rec))))))
                 (.finally (fn []
                             (reset! oauth/client nil)
                             (done))))))))

(deftest crosspost-facets-test
  (testing "crossposts only link and mention facets to Bluesky"
    (async done
           (h/with-dom-async! (h/make-element "main" {:id "root"})
             (fn [_]
               (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
                 (fn [_]
                   (let [mock-client (h/make-mock-client "did:plc:gijpvbkdbr56kazbdjhfvb3d")
                         tid (util/now)
                         facets [{"index" {"byteStart" 0 "byteEnd" 8}
                                  "features" [{"$type" "social.parfait.richtext.facet#bold"}]}
                                 {"index" {"byteStart" 9 "byteEnd" 28}
                                  "features" [{"$type" "app.bsky.richtext.facet#link"
                                               "uri" "https://example.com"}]}]
                         create-crossposted-log #'oauth/create-crossposted-log]
                     (reset! oauth/client mock-client)
                     (-> (create-crossposted-log tid "**bold** https://example.com" facets)
                         (.then (fn [_]
                                  (let [rec (:record (first (:createRecord @(.-calls mock-client))))]
                                    (is (= [{:index {:byteStart 9 :byteEnd 28}
                                             :features [{:$type "app.bsky.richtext.facet#link"
                                                         :uri "https://example.com"}]}]
                                           (:facets rec))))))
                         (.finally (fn []
                                     (reset! oauth/client nil)
                                     (done))))))))))))

(deftest crossposted-log-test
  (testing "create-crossposted-log truncates to 300 graphemes and reuses TID rkey"
    (async done
           (h/with-dom-async! (h/make-element "main" {:id "root"})
             (fn [_]
               (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
                 (fn [_]
                   (let [mock-client (h/make-mock-client "did:plc:gijpvbkdbr56kazbdjhfvb3d")
                         tid (util/now)
                    ;; 310 emoji graphemes
                         long-text (apply str (repeat 310 "🐇"))
                         create-crossposted-log #'oauth/create-crossposted-log]
                     (reset! oauth/client mock-client)
                     (-> (create-crossposted-log tid long-text)
                         (.then (fn [_]
                                  (let [call (first (:createRecord @(.-calls mock-client)))
                                        rec (:record call)]
                                    (is (= "app.bsky.feed.post" (:$type rec)))
                                    (is (= tid (:rkey call)))
                                    (is (true? (:validate call)))
                               ;; 296 graphemes + "..." (3 chars) = 299 graphemes <= 300
                                    (is (<= (count (util/grapheme-segments (:text rec))) 300))
                                    (is (str/ends-with? (:text rec) "..."))
                                    (is (= "app.bsky.embed.external" (get-in rec [:embed :$type])))
                                    (is (= (str "https://log.bunniesin.space/?log=" tid)
                                           (get-in rec [:embed :external :uri]))))))
                         (.finally (fn []
                                     (reset! oauth/client nil)
                                     (done))))))))))))

(deftest crosspost-preserves-angle-brackets-with-facets-test
  (testing "does not strip <...> as HTML when rich text facets are present"
    (async done
           (h/with-dom-async! (h/make-element "main" {:id "root"})
             (fn [_]
               (h/with-mock-location-async! {:href "https://log.bunniesin.space/"}
                 (fn [_]
                   (let [mock-client (h/make-mock-client "did:plc:gijpvbkdbr56kazbdjhfvb3d")
                         tid (util/now)
                         content "a <b> https://example.com"
                         facets [{"index" {"byteStart" 6 "byteEnd" 25}
                                  "features" [{"$type" "app.bsky.richtext.facet#link"
                                               "uri" "https://example.com"}]}]
                         create-crossposted-log #'oauth/create-crossposted-log]
                     (reset! oauth/client mock-client)
                     (-> (create-crossposted-log tid content facets)
                         (.then (fn [_]
                                  (let [rec (:record (first (:createRecord @(.-calls mock-client))))]
                                    (is (= content (:text rec)))
                                    (is (= [{:index {:byteStart 6 :byteEnd 25}
                                             :features [{:$type "app.bsky.richtext.facet#link"
                                                         :uri "https://example.com"}]}]
                                           (:facets rec))))))
                         (.finally (fn []
                                     (reset! oauth/client nil)
                                     (done))))))))))))
