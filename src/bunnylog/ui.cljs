(ns bunnylog.ui
  (:require [bunnylog.config :as config]
            [clojure.string :as str]))

(defn root [] (js/document.getElementById "root"))

(defonce ^:private date-formatter
  (js/Intl.DateTimeFormat. "en-GB" #js {:timeStyle "long" :dateStyle "short"}))

(defn format-date-full [date]
  (-> (js/Intl.DateTimeFormat. "en-GB" #js {:timeStyle "long" :dateStyle "short"})
      (.format date)))

(defn format-time [date]
  (-> (js/Intl.DateTimeFormat. "en-GB" #js {:timeStyle "short"})
      (.format date)))

(defn format-date [date]
  (-> (js/Intl.DateTimeFormat. "en-GB" #js {:dateStyle "short"})
      (.format date)))

(defn- placeholder-map []
  {"unauth-op-contact-list"
   (->> config/instance-operator-contacts
        (map (fn [{:keys [type value]}] (str "<li>" type ": " value "</li>")))
        (str/join "\n"))
   "unauth-op-contacts-msg" config/instance-operator-handle
   "preview-latest-handle" config/default-preview-handle
   "log-perma-date" format-date})

(defn- placeholder-keys [html]
  (map second (re-seq #"\{([a-z-]+)\}" html)))

(defn replace-placeholders!
  "Initialization function for non-dynamic placeholders."
  []
  (doseq [element (array-seq (.querySelectorAll (root) ".with-holder:not(.lazy)"))]
    (let [replaced (reduce (fn [html key]
                             (let [placeholder (get (placeholder-map) key)]
                               (if (fn? placeholder)
                                 html ; unsupported here
                                 (do (js/console.info "[APP]" "Applying placeholder" key)
                                     (str/replace html (str "{" key "}") placeholder)))))
                           (.-innerHTML element)
                           (placeholder-keys (.-innerHTML element)))]
      (set! (.-innerHTML element) replaced))))

(defn replace-placeholder-for!
  "Replaces a placeholder inside of an element, one placeholder at a time."
  [element name data]
  (when (and element
             (or (.contains (.-classList element) "with-holder")
                 (.contains (.-classList element) "lazy")))
    (let [html (.-innerHTML element)
          placeholder (get (placeholder-map) name)]
      (when (some? placeholder)
        (set! (.-innerHTML element)
              (reduce (fn [html key]
                        (if (not= key name)
                          html
                          (if (fn? placeholder)
                            (do (js/console.info "[APP]" "Applying placeholder" name
                                                 "with string" (str "\"" data "\""))
                                (str/replace html (str "{" key "}") (placeholder data)))
                            (do (js/console.info "[APP]" "Applying placeholder" name)
                                (str/replace html (str "{" key "}") placeholder)))))
                      html
                      (placeholder-keys html)))))))

(defn display-error [context message]
  (let [kind (case context
               "login" "Login error:"
               "oauth" "OAuth Error:"
               "create" "Error while creating micro.json:"
               "fetchPreview" "Error while fetching log:"
               "fetchPreviewList" "Error while fetching latest logs:"
               "migration" "Migration was interrupted by an error:"
               "Unknown error:")]
    (js/alert (str kind " " message))))

(defn toggle-loading! []
  (when-let [loader (js/document.getElementById "loader")]
    (.toggle (.-classList loader) "hidden")))

(defn- migration-prompt []
  (js/document.getElementById "migration-prompt"))

(defn show-migration-dialog! []
  (.showModal (migration-prompt)))

(defn close-migration-dialog! []
  (.close (migration-prompt)))

(defn disable-buttons-while-migrating! []
  (let [prompt (migration-prompt)]
    (doseq [button (array-seq (.querySelectorAll prompt "button"))]
      (set! (.-disabled button) true)
      (set! (.-ariaBusy button) "true"))
    (set! (.-innerText (.querySelector prompt "button[type=submit]"))
          "Migrating, please wait...")))
