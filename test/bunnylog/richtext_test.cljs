(ns bunnylog.richtext-test
  (:require [bunnylog.richtext :as richtext]
            [bunnylog.test-helpers :as h]
            [cljs.test :refer [async deftest is testing]]
            [clojure.string :as str]))

(def ^:private parfait "social.parfait.richtext.facet")
(def ^:private bsky "app.bsky.richtext.facet")

(defn- types-of [facets]
  (mapv #(get-in % ["features" 0 "$type"]) facets))

(defn- facet-with [type index & [extra]]
  {"index" index
   "features" [(merge {"$type" type} extra)]})

(deftest parse-formatting-test
  (async done
         (let [content "**bold** and *italic* and ~~gone~~ and `code`"]
           (-> (richtext/parse content)
               (.then (fn [{:keys [text facets]}]
                        (testing "markers stay in the text"
                          (is (= content text)))
                        (testing "all four formatting features are found"
                          (is (= [(str parfait "#bold")
                                  (str parfait "#italic")
                                  (str parfait "#strikethrough")
                                  (str parfait "#code")]
                                 (types-of facets))))
                        (testing "the facets cover only the words, not the markers"
                          (is (= [{"byteStart" 2 "byteEnd" 6}
                                  {"byteStart" 14 "byteEnd" 20}
                                  {"byteStart" 28 "byteEnd" 32}
                                  {"byteStart" 40 "byteEnd" 44}]
                                 (mapv #(get % "index") facets))))))
               (.then (fn [_] (done)))))))

(deftest parse-ignores-embedded-markers-test
  (async done
         (-> (richtext/parse "2*3*4 and snake_case stay plain")
             (.then (fn [{:keys [facets]}]
                      (is (empty? facets))))
             (.then (fn [_] (done))))))

(deftest parse-code-keeps-links-plain-test
  (async done
         (.then
          (.then (richtext/parse "`https://example.com`")
                 (fn [{:keys [facets]}]
                   (is (= [(str parfait "#code")] (types-of facets)))))
          (fn [_] (done)))))

(deftest parse-byte-offsets-test
  (async done
         (-> (richtext/parse "🐇 **bold**")
             (.then (fn [{:keys [facets]}]
                 ;; the rabbit is four UTF-8 bytes, the space one, the markers two
                      (is (= {"byteStart" 7 "byteEnd" 11}
                             (get (first facets) "index")))))
             (.then (fn [_] (done))))))

(deftest parse-link-test
  (async done
         (-> (richtext/parse "see https://example.com/a?b=1, thanks")
             (.then (fn [{:keys [facets]}]
                      (is (= [(str bsky "#link")] (types-of facets)))
                      (is (= "https://example.com/a?b=1"
                             (get-in facets [0 "features" 0 "uri"])))
                      (is (= {"byteStart" 4 "byteEnd" 29}
                             (get (first facets) "index")))))
             (.then (fn [_] (done))))))

(deftest parse-mention-test
  (async done
         (let [p (h/with-mock-fetch!
                   (fn [url _]
                     (is (str/includes? url "com.atproto.identity.resolveHandle"))
                     (h/json-response {:did "did:plc:alice"}))
                   (fn [_]
                     (richtext/parse "hi @alice.bsky.social!")))]
           (.then
            (.then p
                   (fn [{:keys [facets]}]
                     (is (= [(str bsky "#mention")] (types-of facets)))
                     (is (= "did:plc:alice" (get-in facets [0 "features" 0 "did"])))
                     (is (= {"byteStart" 3 "byteEnd" 21}
                            (get (first facets) "index")))))
            (fn [_] (done))))))

(deftest render-html-test
  (testing "hides markers and renders formatting"
    (let [facets [(facet-with (str parfait "#bold") {"byteStart" 2 "byteEnd" 6})]]
      (is (= "<p><strong>bold</strong></p>"
             (richtext/render-html "**bold**" facets)))))

  (testing "renders links and mentions"
    (let [facets [(facet-with (str bsky "#link") {"byteStart" 0 "byteEnd" 19}
                              {"uri" "https://example.com"})
                  (facet-with (str bsky "#mention") {"byteStart" 20 "byteEnd" 26}
                              {"did" "did:plc:alice"})]]
      (is (= "<p><a href=\"https://example.com\" target=\"_blank\" rel=\"noopener noreferrer\">https://example.com</a> <a href=\"https://bsky.app/profile/did:plc:alice\">@alice</a></p>"
             (richtext/render-html "https://example.com @alice" facets)))))

  (testing "escapes text and keeps paragraphs and line breaks"
    (is (= "<p>a &lt;b&gt; &amp; c</p>"
           (richtext/render-html "a <b> & c" [])))
    (is (= "<p>first<br />line</p><p>second</p>"
           (richtext/render-html "first\nline\n\nsecond" []))))

  (testing "ignores unsafe link schemes"
    (let [facets [(facet-with (str bsky "#link") {"byteStart" 0 "byteEnd" 5}
                              {"uri" "javascript:alert(1)"})]]
      (is (= "<p>click</p>"
             (richtext/render-html "click" facets)))))

  (testing "round-trips parsed content"
    (async done
           (-> (richtext/parse "**bold** & <hi>")
               (.then (fn [{:keys [text facets]}]
                        (is (= "<p><strong>bold</strong> &amp; &lt;hi&gt;</p>"
                               (richtext/render-html text facets)))))
               (.then (fn [_] (done)))))))

(deftest nested-formatting-test
  (async done
         (.then
          (.then (richtext/parse "**see https://example.com now**")
                 (fn [{:keys [text facets]}]
                   (is (= [(str parfait "#bold") (str bsky "#link")]
                          (types-of facets)))
                   (is (= "<p><strong>see <a href=\"https://example.com\" target=\"_blank\" rel=\"noopener noreferrer\">https://example.com</a> now</strong></p>"
                          (richtext/render-html text facets)))))
          (fn [_] (done)))))

(deftest link-inside-markers-and-mention-in-url-test
  (async done
         (let [p (h/with-mock-fetch!
                   (fn [_ _]
                     (js/Promise.reject "should not resolve @handle inside URL"))
                   (fn [_]
                     (richtext/parse "**https://example.com/@alice.bsky.social**")))]
           (.then
            (.then p
                   (fn [{:keys [text facets]}]
                     (is (= [(str bsky "#link") (str parfait "#bold")]
                            (types-of facets)))
                     (is (= "https://example.com/@alice.bsky.social"
                            (get-in facets [0 "features" 0 "uri"])))
                     (is (= "<p><strong><a href=\"https://example.com/@alice.bsky.social\" target=\"_blank\" rel=\"noopener noreferrer\">https://example.com/@alice.bsky.social</a></strong></p>"
                            (richtext/render-html text facets)))))
            (fn [_] (done))))))

(deftest bsky-facets-test
  (testing "drops formatting, keeps links and mentions"
    (let [facets [(facet-with (str parfait "#bold") {"byteStart" 0 "byteEnd" 4})
                  (facet-with (str bsky "#link") {"byteStart" 5 "byteEnd" 9}
                              {"uri" "https://a.b"})
                  (facet-with (str bsky "#mention") {"byteStart" 10 "byteEnd" 14}
                              {"did" "did:plc:x"})]]
      (is (= [(str bsky "#link") (str bsky "#mention")]
             (types-of (richtext/bsky-facets facets)))))))

(deftest fit-facets-test
  (testing "drops facets pointing past a truncated crosspost"
    (let [facets [(facet-with (str bsky "#link") {"byteStart" 0 "byteEnd" 4}
                              {"uri" "https://a.b"})]]
      (is (empty? (richtext/fit-facets facets "hi")))
      (is (= 1 (count (richtext/fit-facets facets "hello world")))))))
