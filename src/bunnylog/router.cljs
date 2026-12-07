(ns bunnylog.router
  (:require [goog.string :as gstr]
            [goog.string.format]))

(defonce ^:private nav-hooks (atom {}))

(defn- root []
  (js/document.querySelector "main[data-currentpage]"))

(defn- tabs []
  (seq (js/document.querySelectorAll "nav[role=tablist] > button.router-link[role=tab]")))

(defn- trigger-navigation-hooks! [route]
  (doseq [hook (get @nav-hooks route [])]
    (hook)))

(defn- receive-navigation! [where]
  (.setAttribute (root) "data-currentpage" where)
  (js/console.info "[ROUTER]" "Navigated to" where)
  (when-let [tab (js/document.querySelector (gstr/format "button.router-link[data-argument=%s]" where))]
    (.setAttribute tab "aria-selected" "true")
    (doseq [el (filter (fn [elt]
                         (not (= elt tab))) (tabs))]
      (.setAttribute el "aria-selected" "false")))
  (trigger-navigation-hooks! where))

(defn- broadcast! [message]
  (js/console.info "[ROUTER]" "broadcasting" #js {:detail #js {:type message}})
  (.dispatchEvent (root)
                  (js/CustomEvent. "broadcast"
                                   #js {:detail #js {:type message}})))

(defn- handle-link-click! [event]
  (.preventDefault event)
  (let [tab-button (.-currentTarget event)
        action (.getAttribute tab-button "data-action")
        argument (.getAttribute tab-button "data-argument")]
    (case action
      "navigate" (receive-navigation! argument)
      "broadcast" (broadcast! argument)
      (js/console.warn "Unknown action type:" action))))

(defn navigate
  "Navigates the single-page app to `where`."
  [where]
  (.dispatchEvent (root)
                  (js/CustomEvent. "router-navigate"
                                   #js {:detail #js {:where where}})))

(defn define-navigation-hook!
  "Registers a callback to run when `route` is navigated to."
  [route callback]
  (swap! nav-hooks update route (fnil conj []) callback))

(defn init! []
  (doseq [anchor (array-seq (.querySelectorAll (root) "button.router-link"))]
    (.addEventListener anchor "click" handle-link-click!))

  (.addEventListener (root) "router-navigate"
                     (fn [event]
                       (receive-navigation! (.-where (.-detail ^js event))))))
