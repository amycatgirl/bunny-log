(ns bunnylog.oauth
  (:require [bunnylog.config :as config]
            [bunnylog.feed :as feed]
            [bunnylog.media :as media]
            [bunnylog.migration :as migration]
            [bunnylog.richtext :as richtext]
            [bunnylog.router :as router]
            [bunnylog.ui :as ui]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(def oauth-scopes
  (str "atproto repo:app.bsky.feed.post?action=create"
       " repo:space.bunniesin.micro.log?action=delete"
       " repo:space.bunniesin.log.entry?action=create"
       " blob:*/*"))

(defonce client (atom nil))
(defonce ^:private oauth-client (atom nil))

(defn- root [] (js/document.querySelector "main[data-currentpage]"))

;; The npm dependencies are loaded by a separate script (src/vendor/atproto.js)
;; before this bundle runs. They expose `globalThis.BunnyLogDeps` instead of
;; being imported, so Closure's advanced optimizer never touches them.
(defn- atproto-deps []
  (aget js/globalThis "BunnyLogDeps"))

(defn- new-client [session]
  ((aget (atproto-deps) "newClient") session))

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

(defn- create-record! [record rkey & [{:keys [validate]}]]
  (let [^js cl @client]
    (.createRecord cl (clj->js record) rkey
                   (clj->js (cond-> {:repo (.-did cl)}
                              validate (assoc :validate true))))))

(defn- set-busy! [form busy?]
  (doseq [input (array-seq (.querySelectorAll form "button, input, textarea"))]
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
                                config/handle-resolver))
      (.then (fn [response] (.json response)))
      (.then (fn [^js data]
               (if (contains? config/allowed-dids (.-did data))
                 true
                 (do (js/console.warn "[OAUTH]" "Unauthorized DID" (.-did data))
                     (router/navigate "log-unauthorized")
                     false))))))

(defn- handle-client-initialized! [^js cl ^js session]
  (js/console.info "[OAUTH]" "Client initialized")
  (.setAttribute (root) "data-state" "authorized")
  (-> (migration/should-migrate? (.-did cl))
      (.then (fn [migrate?]
               (when migrate?
                 (ui/show-migration-dialog!))))))

(defn- initialize-client! [^js result]
  (let [^js session (.-session result)
        state (.-state result)
        cl (new-client session)]
    (if (some? state)
      (js/console.debug "[OAUTH]" "Authenticated" (.-sub session)
                        (str "(state: " state ")"))
      (js/console.info "[OAUTH]" "Restored session" (.-sub session)))
    (reset! client cl)
    ;; getSession validates that the acquired session actually works; it
    ;; throws on failure, which propagates to setup-oauth!'s error handler.
    (-> ((aget (atproto-deps) "getSession") cl)
        (.then (fn [^js session-data]
                 (handle-client-initialized! cl session-data))))))

(defn- setup-oauth! []
  (-> (load-oauth-client
       #js {:clientId (client-id)
            :handleResolver "https://bsky.social"})
      (.then (fn [client]
               (reset! oauth-client client)
               (.init client)))
      (.then (fn [result]
               (when (some? result)
                 (initialize-client! result))))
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
  (when-let [^js cl @client]
    ;; do not revoke if we aren't logged in
    (let [^js client @oauth-client]
      (.revoke client (.-did cl))
      (.reload js/location))))

(defn- generate-embed-for-content [content-length content tid]
  {"$type" "app.bsky.embed.external"
   "external" {"uri" (str (.-href js/location) "?log=" tid)
               "title" "View in bunny log"
               ;; skip the description when it would just repeat the text
               "description" (if (> content-length 63)
                               (str (subs content 0 (min 60 (count content))) "...")
                               "")}})

(defn- create-crossposted-log [tid content & [facets]]
  (let [plain (if (seq facets) content (util/strip-html content))
        segments (util/grapheme-segments plain)
        truncated? (> (count segments) 300)
        prefix (if truncated?
                 (str/join "" (take 296 segments))
                 (str/join "" segments))
        text (if truncated? (str prefix "...") prefix)
        bsky-facets (richtext/fit-facets (richtext/bsky-facets facets) prefix)]
    (create-record!
     (cond-> {"$type" "app.bsky.feed.post"
              "text" text
              "embed" (generate-embed-for-content
                       (count segments) content tid)
              "createdAt" (.toISOString (js/Date.))}
       (seq bsky-facets) (assoc "facets" bsky-facets))
     tid
     {:validate true})))

(defn- create-log-record! [content tid bluesky-post embed facets]
  ;; The record is assembled via JS interop so an embed (which carries opaque
  ;; blob references) is never round-tripped through clj->js.
  (let [^js cl @client
        record #js {"$type" config/collection
                    "content" content
                    "createdAt" (.toISOString (js/Date.))}]
    (when bluesky-post
      (aset record "blueskyPost"
            #js {"uri" (get bluesky-post "uri")
                 "cid" (get bluesky-post "cid")}))
    (when embed
      (aset record "embed" embed))
    (when (seq facets)
      (aset record "facets" (clj->js facets)))
    (.createRecord cl record tid (clj->js {:repo (.-did cl)}))))

(defn- upload-attachments!
  "Uploads all selected files and returns a promise of the #media embed."
  [^js cl form]
  (let [^js input (.querySelector form "#log-attachments")
        files (array-seq (.-files input))]
    (when (> (count files) media/max-attachments)
      (throw (js/Error. (str "too many attachments (max "
                             media/max-attachments ")"))))
    (doseq [^js file files]
      (when-let [error (media/validate-file file)]
        (throw (js/Error. (str "\"" (.-name file) "\" " error)))))
    (-> (js/Promise.all
         (into-array (map (fn [^js file]
                            ((aget (atproto-deps) "uploadBlob")
                             cl file (.-type file)))
                          files)))
        (.then (fn [blob-refs]
                 (media/media-embed (mapv media/attachment->record blob-refs)))))))

(defn- build-embed!
  "Returns a promise resolving to the entry's embed JS object, or nil.

  Attachments and a gallery are mutually exclusive; the form enforces this in
  the UI, and this is the authoritative check."
  [^js cl form]
  (let [gallery (media/parse-gallery-input
                 (.-value (.querySelector form "#log-gallery")))
        files (array-seq (.-files (.querySelector form "#log-attachments")))]
    (cond
      (and gallery (pos? (count files)))
      (throw (js/Error. "attachments and a gallery are mutually exclusive"))

      gallery (js/Promise.resolve (media/gallery-embed gallery))

      (pos? (count files)) (upload-attachments! cl form)

      :else (js/Promise.resolve nil))))

(defn- crosspost! [content tid facets embed]
  (-> (create-crossposted-log tid content facets)
      (.then (fn [^js response]
               (let [^js data (.-body response)]
                 (create-log-record! content tid
                                     {"uri" (.-uri data)
                                      "cid" (.-cid data)}
                                     embed facets))))))

(defn- reset-composer! [form]
  (let [^js file-input (.querySelector form "#log-attachments")
        ^js gallery-input (.querySelector form "#log-gallery")]
    (set! (.-value file-input) "")
    (set! (.-value gallery-input) "")
    (media/render-composer-previews!
     (.querySelector form "#log-attachments-previews") [])))

(defn- create-log! [content form]
  (set-busy! form true)
  (let [tid (util/now)]
    (-> (richtext/parse content)
        (.then (fn [{:keys [text facets]}]
                 (-> (build-embed! @client form)
                     (.then (fn [embed]
                              (if (.-checked (.querySelector form "#do-crosspost"))
                                (crosspost! text tid facets embed)
                                (create-log-record! text tid nil embed facets)))))))
        (.then (fn [_] (router/navigate "log-preview")))
        (.catch (fn [error]
                  (ui/display-error "create" (str error))
                  (js/console.error error)))
        (.finally (fn []
                    (set-busy! form false)
                    ;; reset the form
                    (set! (.-value (.querySelector form "#log-content")) "")
                    (reset-composer! form))))))

(defn start-migration! []
  (let [^js cl @client]
    (-> (migration/migrate-records-to-new-lexicon cl (.-did cl))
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

  (let [log-form (js/document.getElementById "log-form")
        ^js file-input (.querySelector log-form "#log-attachments")
        ^js gallery-input (.querySelector log-form "#log-gallery")
        previews (.querySelector log-form "#log-attachments-previews")
        render-previews! (fn []
                           (media/render-composer-previews!
                            previews (array-seq (.-files file-input))))]
    (.addEventListener log-form "submit"
                       (fn [event]
                         (.preventDefault event)
                         (create-log! (.-value (.querySelector log-form "#log-content"))
                                      log-form)))
    (.addEventListener file-input "change"
                       (fn []
                         ;; attachments and gallery are mutually exclusive
                         (when (pos? (.-length (.-files file-input)))
                           (set! (.-value gallery-input) ""))
                         (render-previews!)))
    (.addEventListener gallery-input "input"
                       (fn []
                         (when-not (str/blank? (.-value gallery-input))
                           (set! (.-value file-input) "")
                           (render-previews!)))))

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
