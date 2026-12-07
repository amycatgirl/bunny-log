(ns bunnylog.microcosm-test
  (:require [bunnylog.microcosm :as microcosm]
            [bunnylog.test-helpers :as h]
            [cljs.test :refer [async deftest is testing]]))

(deftest get-backlinks-test
  (testing "queries Constellation getBacklinks with subject, source, and options"
    (async done
           (h/with-mock-fetch!
             (fn [_url _]
               (h/json-response {:total 1 :linking_records [{:did "did:plc:xyz"}]}))
             (fn [calls]
               (-> (microcosm/get-backlinks "at://did:plc:abc/app.bsky.feed.post/123"
                                            "app.bsky.feed.like:subject.uri"
                                            {:limit 10})
                   (.then (fn [data]
                            (let [req-url (js/URL. (:url (first @calls)))]
                              (is (= "https://constellation.microcosm.blue/xrpc/blue.microcosm.links.getBacklinks"
                                     (str (.-origin req-url) (.-pathname req-url))))
                              (is (= "at://did:plc:abc/app.bsky.feed.post/123"
                                     (.get (.-searchParams req-url) "subject")))
                              (is (= "app.bsky.feed.like:subject.uri"
                                     (.get (.-searchParams req-url) "source")))
                              (is (= "10" (.get (.-searchParams req-url) "limit")))
                              (is (= 1 (.-total data))))))
                   (.finally done)))))))

(deftest get-backlinks-count-test
  (testing "returns total count from Constellation"
    (async done
           (h/with-mock-fetch!
             (fn [_url _] (h/json-response {:total 42}))
             (fn [_calls]
               (-> (microcosm/get-backlinks-count "at://did:plc:abc/app.bsky.feed.post/123"
                                                  "app.bsky.feed.like:subject.uri")
                   (.then (fn [total]
                            (is (= 42 total))))
                   (.finally done))))))

  (testing "rejects when Constellation returns non-OK HTTP status"
    (async done
           (h/with-mock-fetch!
             (fn [_url _] (h/json-response {:error "ServerError"} 503 "Service Unavailable"))
             (fn [_calls]
               (-> (microcosm/get-backlinks-count "at://did:plc:abc/app.bsky.feed.post/123"
                                                  "app.bsky.feed.like:subject.uri")
                   (.then (fn [_] (is false "Expected promise to reject")))
                   (.catch (fn [err]
                             (is (re-find #"Service Unavailable" (.-message err)))))
                   (.finally done)))))))
