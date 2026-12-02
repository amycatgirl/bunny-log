(ns bunnylog.oauth
  (:require [bunnylog.config :as config]
            [bunnylog.feed :as feed]
            [bunnylog.migration :as migration]
            [bunnylog.router :as router]
            [bunnylog.ui :as ui]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(def oauth-scopes
  (str "atproto repo:app.bsky.feed.post?action=create"
       " repo:space.bunniesin.micro.log?action=delete"
       " repo:space.bunniesin.log.entry?action=create"))

(defonce agent (atom nil))
(defonce ^:private oauth-client (atom nil))

(defn- root [] (js/document.querySelector "main[data-currentpage]"))

;; The npm dependencies are loaded by a separate script (src/vendor/atproto.js)
;; before this bundle runs. They expose `globalThis.BunnyLogDeps` instead of
;; being imported, so Closure's advanced optimizer never touches them.
(defn- atproto-deps []
  (aget js/globalThis "BunnyLogDeps"))

(defn- create-agent [session]
  ((aget (atproto-deps) "createAgent") session))

(defn- load-oauth-client [options]
  ((aget (atproto-deps) "loadOAuthClient") options))


(defn- local? []
  (contains? #{"localhost" "127.0.0.1"} (.-hostname js/location)))

(defn- client-id []
  (if (local?)
    ;; see https://atproto.com/specs/oauth#localhost-client-development
    (let [redirect-url (js/URL. (.-origin js/location))
          _ (set! (.-hostname redirect-url) "127.0.0.1")
          params (js/URLSearchParams.)]
      (.set params "scope" oauth-scopes)
      (.set params "redirect_uri" (.toString redirect-url))
      (str "http://localhost?" (.toString params)))
    (str "https://" (.-host js/location) "/oauth-client-metadata.json")))

(defn- ^js agent-service [^js ag]
  (.-server (.-atproto (.-com ag))))

(defn- create-record! [record]
  (let [^js ag @agent]
    (.createRecord (.-repo (.-atproto (.-com ag))) (clj->js record))))

(defn- set-busy! [form busy?]
  (doseq [input (array-seq (.querySelectorAll form "button, input[type=checkbox]"))]
    (if busy?
      (do (set! (.-disabled input) true)
          (.setAttribute input "aria-busy" "true"))
      (do (set! (.-disabled input) false)
          (.removeAttribute input "aria-busy")))))

(defn- before-login
  "Checks whether the account behind `identifier` is allowed on this instance."
  [identifier]
  (js/console.debug "[OAUTH]" "performing beforeLogin check for handle" identifier)
  (-> (js/fetch (util/make-xrpc "com.atproto.identity.resolveHandle"
                                {:handle identifier}
                                "https://api.bsky.app"))
      (.then (fn [response] (.json response)))
      (.then (fn [^js data]
               (if (contains? config/allowed-dids (.-did data))
                 true
                 (do (js/console.warn "[OAUTH]" "Unauthorized DID" (.-did data))
                     (router/navigate "log-unauthorized")
                     false))))))

(defn- handle-agent-initialized! [^js ag ^js response]
  (if (.-success response)
    (do
      (js/console.info "[OAUTH]" "Agent initialized")
      (.setAttribute (root) "data-state" "authorized")
      (-> (migration/should-migrate? (.-did ag))
          (.then (fn [migrate?]
                   (when migrate?
                     (ui/show-migration-dialog!))))))
    (do
      (js/console.error "[OAUTH]" "Could not acquire session" response)
      (throw (js/Error. (js/JSON.stringify response))))))

(defn- initialize-agent! [^js result]
  (let [^js session (.-session result)
        state (.-state result)
        ag (create-agent session)]
    (if (some? state)
      (js/console.debug "[OAUTH]" "Authenticated" (.-sub session)
                        (str "(state: " state ")"))
      (js/console.info "[OAUTH]" "Restored session" (.-sub session)))
    (reset! agent ag)
    (-> (.getSession (agent-service ag))
        (.then (fn [response]
                 (handle-agent-initialized! ag response))))))

(defn- setup-oauth! []
  (-> (load-oauth-client
       #js {:clientId (client-id)
            :handleResolver "https://bsky.social"})
      (.then (fn [client]
               (reset! oauth-client client)
               (.init client)))
      (.then (fn [result]
               (when (some? result)
                 (initialize-agent! result))))
      (.catch (fn [error]
                (let [message (str error)]
                  (if (str/includes? message "Redirecting to loopback IP")
                    (js/console.info "[OAUTH]" message)
                    (ui/display-error "oauth" message)))))))

(defn- perform-login! [identifier form]
  (set-busy! form true)
  (-> (before-login identifier)
      (.then (fn [allowed?]
               (when allowed?
                 (let [^js client @oauth-client]
                   (.signIn client identifier
                            #js {:state (.randomUUID js/crypto)
                                 :signal (.-signal (js/AbortController.))})))))
      (.catch (fn [error]
                (ui/display-error "login" (str error))
                (js/console.error error)))
      (.finally (fn [] (set-busy! form false)))))

(defn- revoke-session! []
  (when-let [^js ag @agent]
    ;; do not revoke if we aren't logged in
    (let [^js client @oauth-client]
      (.revoke client (.-did ag))
      (.reload js/location))))

(defn- generate-embed-for-content [content-length content tid]
  {"$type" "app.bsky.embed.external"
   "external" {"uri" (str (.-href js/location) "?log=" tid)
               "title" "View in bunny log"
               ;; skip the description when it would just repeat the text
               "description" (if (> content-length 63)
                               (str (subs content 0 (min 60 (count content))) "...")
                               "")}})

(defn- create-crossposted-log [tid content]
  (let [segments (util/grapheme-segments (util/strip-html content))
        text (if (> (count segments) 300)
               (str (str/join "" (take 296 segments)) "...")
               (str/join "" segments))
        ^js ag @agent]
    (create-record! {:repo (.-did ag)
                     :collection "app.bsky.feed.post"
                     :rkey tid
                     :validate true
                     :record {"$type" "app.bsky.feed.post"
                              "text" text
                              "embed" (generate-embed-for-content
                                       (count segments) content tid)
                              "createdAt" (.toISOString (js/Date.))}})))

(defn- create-log-record! [content tid bluesky-post]
  (let [^js ag @agent]
    (create-record! {:repo (.-did ag)
                     :collection config/collection
                     :rkey tid
                     :record (cond-> {"$type" config/collection
                                      "content" content
                                      "createdAt" (.toISOString (js/Date.))}
                               bluesky-post (assoc "blueskyPost" bluesky-post))})))

(defn- crosspost! [content tid]
  (-> (create-crossposted-log tid content)
      (.then (fn [^js response]
               (when-not (.-success response)
                 (throw (js/Error. (js/JSON.stringify response))))
               (let [^js data (.-data response)]
                 (create-log-record! content tid
                                     {"uri" (.-uri data)
                                      "cid" (.-cid data)}))))))

(defn- create-log! [content form]
  (set-busy! form true)
  (let [tid (util/now)]
    (-> (if (.-checked (.querySelector form "#do-crosspost"))
          (crosspost! content tid)
          (create-log-record! content tid nil))
        (.then (fn [_] (router/navigate "log-preview")))
        (.catch (fn [error]
                  (ui/display-error "create" (str error))
                  (js/console.error error)))
        (.finally (fn []
                    (set-busy! form false)
                    ;; reset the form
                    (set! (.-value (.querySelector form "#log-content")) ""))))))

(defn start-migration! []
  (let [^js ag @agent]
    (-> (migration/migrate-records-to-new-lexicon ag (.-did ag))
        (.then (fn [_]
                 (js/console.info "[MIGRATION]"
                                  "Migration done, closing dialog and fetching entries.")
                 (feed/fetch-and-display-latest-logs)))
        (.then (fn [_] (ui/close-migration-dialog!)))
        (.catch (fn [error]
                  (ui/display-error "migration" (str error)))))))

(defn init! []
  (setup-oauth!)

  (.addEventListener (root) "broadcast"
                     (fn [event]
                       (js/console.info "[ATPROTO]" "received" event)
                       (let [detail (.-detail ^js event)]
                         (case (.-type detail)
                           "destroy" (revoke-session!)
                           (js/console.warn "Unknown broadcasted type" (.-type detail))))))

  (let [log-form (js/document.getElementById "log-form")]
    (.addEventListener log-form "submit"
                       (fn [event]
                         (.preventDefault event)
                         (create-log! (.-value (.querySelector log-form "#log-content"))
                                      log-form))))

  (let [login-form (js/document.getElementById "login-form")]
    (.addEventListener login-form "submit"
                       (fn [event]
                         (.preventDefault event)
                         (perform-login! (.-value (.querySelector login-form "input[name=handle]"))
                                         login-form))))

  (.addEventListener (.querySelector (js/document.getElementById "migration-prompt")
                                     "button[type=submit]")
                     "click"
                     (fn [event]
                       (.preventDefault event)
                       (ui/disable-buttons-while-migrating!)
                       (start-migration!))))
