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
