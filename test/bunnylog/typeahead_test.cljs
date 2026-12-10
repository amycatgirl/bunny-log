(ns bunnylog.typeahead-test
  (:require [bunnylog.config :as config]
            [bunnylog.test-helpers :as h]
            [bunnylog.typeahead :as typeahead]
            [cljs.test :refer [async deftest is testing]]))

(deftest typeahead-render-and-selection-test
  (testing "renders actor results and populates input on click"
    (let [root (h/make-element "main" {:id "root"})
          input (h/make-element "input" {:id "handle-input"
                                         :class "with-typeahead"
                                         :attrs {"type" "text"}})
          results (h/make-element "div" {:class "typeahead-results"
                                         :attrs {"data-for" "handle-input"}})]
      (.appendChild root input)
      (.appendChild root results)
      (h/with-dom! root
        (fn [_]
          (#'typeahead/render-results!
           input results
           #js [#js {:handle "bunniesin.space"
                     :displayName "bunny"
                     :avatar "https://cdn.example/avatar.png"}
                #js {:handle "noavatar.bsky.social"}])
          (is (.contains (.-classList results) "show"))
          (is (= 2 (.-length (.-children results))))
          (let [first-row (aget (.-children results) 0)
                second-row (aget (.-children results) 1)]
            (is (some? (.querySelector first-row "img")))
            (is (some? (.querySelector second-row ".placeholder")))
            (.dispatchEvent first-row (js/CustomEvent. "click"))
            (is (= "bunniesin.space" (.-value input)))
            (is (not (.contains (.-classList results) "show"))))))))

  (testing "shows empty state when no actors match"
    (let [root (h/make-element "main" {:id "root"})
          input (h/make-element "input" {:id "handle-input"})
          results (h/make-element "div" {:class "typeahead-results"})]
      (h/with-dom! root
        (fn [_]
          (#'typeahead/render-results! input results #js [])
          (is (= "<div class=\"empty\">no results</div>" (.-innerHTML results)))
          (is (.contains (.-classList results) "show")))))))

(deftest typeahead-search-actors-xrpc-test
  (testing "queries configured typeahead provider with searchActorsTypeahead"
    (async done
           (let [root (h/make-element "main" {:id "root"})
                 input (h/make-element "input" {:id "handle-input"})
                 results (h/make-element "div" {:class "typeahead-results"})]
             (h/with-dom-async! root
               (fn [_]
                 (h/with-mock-fetch!
                   (fn [_url _]
                     (h/json-response {:actors [{:handle "bunniesin.space" :displayName "amy"}]}))
                   (fn [calls]
                     (-> (#'typeahead/search-actors! input results "bunnies")
                         (.then (fn [_]
                                  (let [url (js/URL. (:url (first @calls)))]
                                    (is (= (str config/typeahead-provider
                                                "/xrpc/app.bsky.actor.searchActorsTypeahead")
                                           (str (.-origin url) (.-pathname url))))
                                    (is (= "bunnies" (.get (.-searchParams url) "q")))
                                    (is (= "3" (.get (.-searchParams url) "limit")))
                                    (is (= 1 (.-length (.-children results)))))))
                         (.finally done))))))))))

(deftest mention-at-caret-test
  (testing "detects @mention prefix at the caret"
    (is (= {:start 1 :end 3 :query "al"}
           (#'typeahead/mention-at-caret "@al" 3)))
    (is (= {:start 4 :end 9 :query "al.bs"}
           (#'typeahead/mention-at-caret "hi @al.bs there" 9)))
    (is (nil? (#'typeahead/mention-at-caret "user@example" 12)))
    (is (nil? (#'typeahead/mention-at-caret "hello world" 11)))))

(deftest composer-mention-insertion-and-keyboard-test
  (testing "inserts selected mention at caret and supports keyboard navigation"
    (let [root (h/make-element "main" {:id "root"})
          textarea (h/make-element "textarea" {:id "log-content"
                                               :class "with-typeahead"})
          results (h/make-element "div" {:class "typeahead-results"
                                         :attrs {"data-for" "log-content"}})]
      (.appendChild root textarea)
      (.appendChild root results)
      (h/with-dom! root
        (fn [_]
          (typeahead/setup!)
          (set! (.-value textarea) "hi @al!")
          (set! (.-selectionStart textarea) 6)
          (#'typeahead/render-results!
           textarea results
           #js [#js {:handle "first.bsky.social"}
                #js {:handle "alice.bsky.social"}]
           (fn [el ^js actor] (#'typeahead/insert-mention! el (.-handle actor))))
          (is (.contains (.-classList results) "show"))
          (.dispatchEvent textarea (doto (js/CustomEvent. "keydown") (aset "key" "ArrowDown")))
          (is (.contains (.-classList (aget (.-children results) 1)) "active"))
          (.dispatchEvent textarea (doto (js/CustomEvent. "keydown") (aset "key" "Enter")))
          (is (= "hi @alice.bsky.social !" (.-value textarea)))
          (is (= 22 (.-selectionStart textarea)))
          (is (not (.contains (.-classList results) "show"))))))))
