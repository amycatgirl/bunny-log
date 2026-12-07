(ns bunnylog.migration-test
  (:require [bunnylog.config :as config]
            [bunnylog.migration :as migration]
            [bunnylog.test-helpers :as h]
            [cljs.test :refer [async deftest is testing]]))

(deftest should-migrate-test
  (testing "returns true when repo collections include legacy namespace"
    (async done
           (h/with-mock-fetch!
             (fn [_url _]
               (h/json-response {:collections [config/collection config/legacy-collection]}))
             (fn [_]
               (-> (migration/should-migrate? "did:plc:abc")
                   (.then (fn [res] (is (true? res))))
                   (.finally done))))))

  (testing "returns false when legacy namespace is absent"
    (async done
           (h/with-mock-fetch!
             (fn [_url _]
               (h/json-response {:collections [config/collection "app.bsky.feed.post"]}))
             (fn [_]
               (-> (migration/should-migrate? "did:plc:abc")
                   (.then (fn [res] (is (false? res))))
                   (.finally done)))))))

(deftest query-all-records-pagination-test
  (testing "paginates through listRecords cursors and extracts rkeys"
    (async done
           (h/with-mock-fetch!
             (fn [url _]
               (let [cursor (.get (.-searchParams (js/URL. url)) "cursor")]
                 (if (nil? cursor)
                   (h/json-response
                    {:cursor "page2"
                     :records [{:uri (str "at://did:plc:abc/" config/legacy-collection "/3k11111111111")
                                :value {:content "first" :createdAt "2026-01-01T00:00:00Z"}}]})
                   (h/json-response
                    {:records [{:uri (str "at://did:plc:abc/" config/legacy-collection "/3k22222222222")
                                :value {:content "second" :createdAt "2026-01-02T00:00:00Z"}}]}))))
             (fn [calls]
               (-> (migration/query-all-records-to-be-migrated "did:plc:abc")
                   (.then (fn [records]
                            (is (= 2 (count @calls)))
                            (is (= [{:rkey "3k11111111111"
                                     :value {:content "first" :createdAt "2026-01-01T00:00:00Z"}}
                                    {:rkey "3k22222222222"
                                     :value {:content "second" :createdAt "2026-01-02T00:00:00Z"}}]
                                   records))))
                   (.finally done)))))))

(deftest migrate-records-batching-test
  (testing "creates new records and deletes legacy records in batches"
    (async done
           (let [client (h/make-mock-client "did:plc:abc")]
             (h/with-mock-fetch!
               (fn [_url _]
                 (h/json-response
                  {:records [{:uri (str "at://did:plc:abc/" config/legacy-collection "/3k1")
                              :value {:$type config/legacy-collection :content "one" :createdAt "2026-01-01T00:00:00Z"}}
                             {:uri (str "at://did:plc:abc/" config/legacy-collection "/3k2")
                              :value {:$type config/legacy-collection :content "two" :createdAt "2026-01-02T00:00:00Z"}}
                             {:uri (str "at://did:plc:abc/" config/legacy-collection "/3k3")
                              :value {:$type config/legacy-collection :content "three" :createdAt "2026-01-03T00:00:00Z"}}]}))
               (fn [_]
                 (h/with-mock-atproto-deps!
                   {}
                   (fn []
                     (-> (migration/migrate-records-to-new-lexicon client "did:plc:abc" 2)
                         (.then (fn [ok?]
                                  (let [writes (:applyWrites @(.-calls client))]
                                    (is (true? ok?))
                              ;; 3 records with batch-size 2 => 2 batches * (create + delete) = 4 applyWrites calls
                                    (is (= 4 (count writes)))
                                    (is (= "did:plc:abc" (:repo (nth writes 0))))
                                    (is (false? (:validate (nth writes 0))))
                                    (is (= "com.atproto.repo.applyWrites#create"
                                           (get-in (nth writes 0) [:writes 0 :$type])))
                                    (is (= config/collection
                                           (get-in (nth writes 0) [:writes 0 :collection])))
                                    (is (= config/collection
                                           (get-in (nth writes 0) [:writes 0 :value :$type])))
                                    (is (= "com.atproto.repo.applyWrites#delete"
                                           (get-in (nth writes 1) [:writes 0 :$type])))
                                    (is (= config/legacy-collection
                                           (get-in (nth writes 1) [:writes 0 :collection]))))))
                         (.finally done)))))))))

  (testing "aborts without deleting legacy records when create batch fails"
    (async done
           (let [client (h/make-mock-client "did:plc:abc")]
             (h/with-mock-fetch!
               (fn [_url _]
                 (h/json-response
                  {:records [{:uri (str "at://did:plc:abc/" config/legacy-collection "/3k1")
                              :value {:content "one" :createdAt "2026-01-01T00:00:00Z"}}]}))
               (fn [_]
                 (h/with-mock-atproto-deps!
                   ;; @atproto/lex surfaces XRPC failures as promise rejections.
                   {:apply-writes-fn (fn [_] (js/Promise.reject (js/Error. "Boom")))}
                   (fn []
                     (-> (migration/migrate-records-to-new-lexicon client "did:plc:abc" 50)
                         (.then (fn [_] (is false "Expected migration to reject")))
                         (.catch (fn [err]
                                   (is (= 1 (count (:applyWrites @(.-calls client)))))
                                   (is (re-find #"Boom" (.-message err)))))
                         (.finally done))))))))))
