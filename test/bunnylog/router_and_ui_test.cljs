(ns bunnylog.router-and-ui-test
  (:require [bunnylog.config :as config]
            [bunnylog.router :as router]
            [bunnylog.test-helpers :as h]
            [bunnylog.ui :as ui]
            [cljs.test :refer [deftest is testing]]
            [clojure.string :as str]))

(deftest router-navigation-and-hooks-test
  (testing "navigate updates data-currentpage and triggers registered hooks"
    (let [root (h/make-element "main" {:id "root"
                                       :attrs {"data-currentpage" "log-preview"}})
          link-nav (h/make-element "button" {:class "router-link"
                                             :attrs {"data-action" "navigate"
                                                     "data-argument" "login"}})
          link-bcast (h/make-element "button" {:class "router-link"
                                               :attrs {"data-action" "broadcast"
                                                       "data-argument" "destroy"}})
          hook-called (atom 0)
          broadcast-type (atom nil)]
      (.appendChild root link-nav)
      (.appendChild root link-bcast)
      (h/with-dom! root
        (fn [_]
          (router/init!)
          (router/define-navigation-hook! "log-new" #(swap! hook-called inc))
          (.addEventListener root "broadcast"
                             (fn [e] (reset! broadcast-type (.-type (.-detail e)))))

          (router/navigate "log-new")
          (is (= "log-new" (.getAttribute root "data-currentpage")))
          (is (= 1 @hook-called))

          (.dispatchEvent link-nav (js/CustomEvent. "click"))
          (is (= "login" (.getAttribute root "data-currentpage")))

          (.dispatchEvent link-bcast (js/CustomEvent. "click"))
          (is (= "destroy" @broadcast-type)))))))

(deftest ui-placeholders-test
  (testing "replace-placeholders! replaces static placeholders and skips .lazy and fn placeholders"
    (let [root (h/make-element "main" {:id "root"})
          static-el (h/make-element "h2" {:class "with-holder"
                                          :html "latest from {preview-latest-handle}"})
          contacts-el (h/make-element "ul" {:class "with-holder"
                                            :html "{unauth-op-contact-list}"})
          lazy-el (h/make-element "h2" {:class "with-holder lazy"
                                        :html "entry from {log-perma-date}"})]
      (.appendChild root static-el)
      (.appendChild root contacts-el)
      (.appendChild root lazy-el)
      (h/with-dom! root
        (fn [_]
          (ui/replace-placeholders!)
          (is (= (str "latest from " config/default-preview-handle)
                 (.-innerHTML static-el)))
          (is (str/includes? (.-innerHTML contacts-el) "<li>bluesky: @bunniesin.space</li>"))
          (is (= "entry from {log-perma-date}" (.-innerHTML lazy-el)))

          (ui/replace-placeholder-for! lazy-el "log-perma-date" (js/Date. "2026-06-01T12:00:00Z"))
          (is (not (str/includes? (.-innerHTML lazy-el) "{log-perma-date}"))))))))

(deftest ui-errors-and-loader-test
  (testing "display-error formats context prefix and toggle-loading! toggles hidden"
    (let [root (h/make-element "main" {:id "root"})
          loader (h/make-element "span" {:id "loader" :class "hidden"})]
      (.appendChild root loader)
      (h/with-dom! root
        (fn [_]
          (h/with-mock-alert!
            (fn [alerts]
              (ui/display-error "login" "bad handle")
              (ui/display-error "other" "oops")
              (is (= ["Login error: bad handle" "Unknown error: oops"] @alerts))))
          (ui/toggle-loading!)
          (is (not (.contains (.-classList loader) "hidden")))
          (ui/toggle-loading!)
          (is (.contains (.-classList loader) "hidden")))))))
