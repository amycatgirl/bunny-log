(ns bunnylog.test-helpers
  (:require [clojure.string :as str]))

;; ---------------------------------------------------------------------------
;; Minimal DOM & Browser Environment for Node (:target :node-test)
;; ---------------------------------------------------------------------------

(defn- decode-basic-entities [s]
  (-> s
      (str/replace "&lt;" "<")
      (str/replace "&gt;" ">")
      (str/replace "&amp;" "&")
      (str/replace "&quot;" "\"")
      (str/replace "&#39;" "'")))

(defn- strip-tags [html]
  (-> (or html "")
      (str/replace #"(?is)<script[^>]*>.*?</script>" "")
      (str/replace #"(?is)<style[^>]*>.*?</style>" "")
      (str/replace #"<[^>]+>" "")
      decode-basic-entities))

(defn- split-classes [s]
  (if (str/blank? s)
    []
    (str/split (str/trim s) #"\s+")))

(defn- make-class-list [node]
  (let [classes (atom (vec (split-classes (get @(.-state node) :class ""))))]
    (letfn [(sync-attr! []
              (swap! (.-state node) assoc :class (str/join " " @classes)))]
      #js {:add (fn [& ks]
                  (doseq [k ks]
                    (when-not (some #{k} @classes)
                      (swap! classes conj k)))
                  (sync-attr!))
           :remove (fn [& ks]
                     (let [drop-set (set ks)]
                       (swap! classes #(vec (remove drop-set %))))
                     (sync-attr!))
           :toggle (fn [k]
                     (if (some #{k} @classes)
                       (do (swap! classes #(vec (remove #{k} %)))
                           (sync-attr!)
                           false)
                       (do (swap! classes conj k)
                           (sync-attr!)
                           true)))
           :contains (fn [k] (boolean (some #{k} @classes)))})))

(defn- matches-simple-selector? [node sel]
  (when (and node (= 1 (.-nodeType node)))
    (let [state @(.-state node)
          tag (str/lower-case (or (.-tagName node) ""))
          id (or (.-id node) "")
          classes (set (split-classes (get state :class "")))
          ;; parse parts: tag, #id, .class, [attr], [attr=val], :not(...)
          not-match (re-find #":not\(([^)]+)\)" sel)
          core-sel (if not-match (str/replace sel #":not\([^)]+\)" "") sel)]
      (and
       (if not-match
         (not (matches-simple-selector? node (second not-match)))
         true)
       (let [tag-m (re-find #"^([a-zA-Z0-9-]+)" core-sel)]
         (if tag-m (= tag (str/lower-case (second tag-m))) true))
       (let [id-m (re-find #"#([a-zA-Z0-9_-]+)" core-sel)]
         (if id-m (= id (second id-m)) true))
       (every? #(contains? classes (second %))
               (re-seq #"\.([a-zA-Z0-9_-]+)" core-sel))
       (every? (fn [[_ attr-name _ val]]
                 (let [actual (get-in state [:attrs attr-name])]
                   (if (some? val)
                     (= actual (str/replace val #"^['\"]|['\"]$" ""))
                     (some? actual))))
               (re-seq #"\[([a-zA-Z0-9_-]+)(=([^]]+))?\]" core-sel))))))

(defn- all-descendants [^js node]
  (mapcat (fn [child]
            (cons child (all-descendants child)))
          (.childrenVec node)))

(defn- query-all [node selector]
  (let [selectors (map str/trim (str/split selector #","))
        desc (all-descendants node)]
    (clj->js
     (vec (filter (fn [el]
                    (some #(matches-simple-selector? el %) selectors))
                  desc)))))

(defn make-element
  ([tag] (make-element tag {}))
  ([tag {:keys [id class attrs text html value checked]}]
   (let [state (atom {:attrs (cond-> (or attrs {})
                               id (assoc "id" id)
                               class (assoc "class" class))
                      :class (or class "")
                      :children []
                      :listeners {}
                      :html (or html "")
                      :text (or text "")
                      :value (or value "")
                      :checked (boolean checked)
                      :disabled false
                      :modal-open false})
         node #js {:nodeType 1
                   :tagName (str/upper-case tag)
                   :state state}]
     (set! (.-childrenVec node)
           (fn [] (:children @state)))
     ;; Define getters/setters via Object.defineProperties for DOM fidelity
     (js/Object.defineProperties
      node
      #js {:id #js {:get (fn [] (get-in @state [:attrs "id"] ""))
                    :set (fn [v] (swap! state assoc-in [:attrs "id"] v))}
           :innerHTML #js {:get (fn [] (:html @state))
                           :set (fn [v]
                                  (swap! state assoc :html (str v) :children []))}
           :textContent #js {:get (fn []
                                    (if (seq (:text @state))
                                      (:text @state)
                                      (let [kids (:children @state)]
                                        (if (seq kids)
                                          (apply str (map #(.-textContent %) kids))
                                          (strip-tags (:html @state))))))
                             :set (fn [v] (swap! state assoc :text (str v) :html (str v) :children []))}
           :innerText #js {:get (fn [] (.-textContent node))
                           :set (fn [v] (set! (.-textContent node) v))}
           :value #js {:get (fn [] (:value @state))
                       :set (fn [v] (swap! state assoc :value (str v)))}
           :checked #js {:get (fn [] (:checked @state))
                         :set (fn [v] (swap! state assoc :checked (boolean v)))}
           :disabled #js {:get (fn [] (:disabled @state))
                          :set (fn [v] (swap! state assoc :disabled (boolean v)))}
           :children #js {:get (fn [] (clj->js (:children @state)))}})
     (set! (.-classList node) (make-class-list node))
     (set! (.-setAttribute node)
           (fn [k v]
             (when (= k "class")
               (swap! state assoc :class (str v)))
             (swap! state assoc-in [:attrs k] (str v))))
     (set! (.-getAttribute node)
           (fn [k] (get-in @state [:attrs k])))
     (set! (.-removeAttribute node)
           (fn [k] (swap! state update :attrs dissoc k)))
     (set! (.-appendChild node)
           (fn [child]
             (if (= 11 (.-nodeType child))
               (doseq [c (array-seq (.-children child))]
                 (.appendChild node c))
               (do (set! (.-parentNode child) node)
                   (swap! state update :children conj child)))
             child))
     (set! (.-replaceChildren node)
           (fn [& children]
             (swap! state assoc :children [] :html "" :text "")
             (doseq [c children]
               (.appendChild node c))))
     (set! (.-querySelectorAll node)
           (fn [sel] (query-all node sel)))
     (set! (.-querySelector node)
           (fn [sel] (aget (query-all node sel) 0)))
     (set! (.-closest node)
           (fn [sel]
             (loop [cur node]
               (when cur
                 (if (matches-simple-selector? cur sel)
                   cur
                   (recur (.-parentNode cur)))))))
     (set! (.-addEventListener node)
           (fn [ev handler]
             (swap! state update-in [:listeners ev] (fnil conj []) handler)))
     (set! (.-dispatchEvent node)
           (fn [event]
             (let [listeners (get-in @state [:listeners (.-type event)] [])]
               (when-not (.-currentTarget event)
                 (try
                   (js/Object.defineProperty event "currentTarget"
                                             #js {:value node :configurable true})
                   (catch :default _)))
               (when-not (.-target event)
                 (try
                   (js/Object.defineProperty event "target"
                                             #js {:value node :configurable true})
                   (catch :default _)))
               (doseq [h listeners]
                 (h event)))
             true))
     (set! (.-showModal node) (fn [] (swap! state assoc :modal-open true)))
     (set! (.-close node) (fn [] (swap! state assoc :modal-open false)))
     node)))

(defn make-text-node [text]
  (let [n #js {:nodeType 3 :textContent (str text)}]
    (set! (.-childrenVec n) (fn [] []))
    n))

(defn make-fragment []
  (let [children (atom [])
        frag #js {:nodeType 11}]
    (js/Object.defineProperty frag "children"
                              #js {:get (fn [] (clj->js @children))})
    (set! (.-appendChild frag)
          (fn [child]
            (swap! children conj child)
            child))
    frag))

(defn make-document [root-el]
  (let [doc-listeners (atom {})
        doc #js {:documentElement root-el
                 :readyState "complete"}]
    (set! (.-createElement doc) (fn [tag] (make-element tag)))
    (set! (.-createTextNode doc) (fn [text] (make-text-node text)))
    (set! (.-createDocumentFragment doc) (fn [] (make-fragment)))
    ;; Mirrors the real DOM: createHTMLDocument lives on document.implementation.
    (set! (.-implementation doc)
          #js {:createHTMLDocument
               (fn [_title]
                 (let [body (make-element "body")]
                   #js {:body body}))})
    (set! (.-getElementById doc)
          (fn [id]
            (if (= (.-id root-el) id)
              root-el
              (.querySelector root-el (str "#" id)))))
    (set! (.-querySelector doc)
          (fn [sel]
            (if (some #(matches-simple-selector? root-el (str/trim %))
                      (str/split sel #","))
              root-el
              (.querySelector root-el sel))))
    (set! (.-querySelectorAll doc)
          (fn [sel]
            (let [sels (map str/trim (str/split sel #","))
                  rest-els (array-seq (.querySelectorAll root-el sel))]
              (clj->js
               (vec (if (some #(matches-simple-selector? root-el %) sels)
                      (cons root-el rest-els)
                      rest-els))))))
    (set! (.-addEventListener doc)
          (fn [ev handler]
            (swap! doc-listeners update ev (fnil conj []) handler)))
    (set! (.-dispatchEvent doc)
          (fn [event]
            (doseq [h (get @doc-listeners (.-type event) [])]
              (h event))
            true))
    doc))

(defn with-dom!
  "Installs a fresh mock `js/document` built around `root-el` for `f`."
  [root-el f]
  (let [prev-doc (.-document js/globalThis)
        doc (make-document root-el)]
    (set! (.-document js/globalThis) doc)
    (try
      (f doc)
      (finally
        (set! (.-document js/globalThis) prev-doc)))))

(defn with-dom-async!
  "Async version of `with-dom!` returning a Promise that restores `js/document` in `.finally`."
  [root-el f]
  (let [prev-doc (.-document js/globalThis)
        doc (make-document root-el)]
    (set! (.-document js/globalThis) doc)
    (-> (js/Promise.resolve (f doc))
        (.finally (fn []
                    (set! (.-document js/globalThis) prev-doc))))))

;; ---------------------------------------------------------------------------
;; Mock fetch / location / alert / agent
;; ---------------------------------------------------------------------------

(defn json-response
  ([data] (json-response data 200 "OK"))
  ([data status status-text]
   #js {:ok (and (>= status 200) (< status 300))
        :status status
        :statusText status-text
        :json (fn [] (js/Promise.resolve (clj->js data)))}))

(defn with-mock-fetch!
  "Installs a mock `js/fetch` calling `(handler url init)` and returns a Promise."
  [handler f]
  (let [prev-fetch (.-fetch js/globalThis)
        calls (atom [])]
    (set! (.-fetch js/globalThis)
          (fn [url init]
            (swap! calls conj {:url (str url) :init init})
            (js/Promise.resolve (handler (str url) init))))
    (-> (js/Promise.resolve (f calls))
        (.finally (fn []
                    (set! (.-fetch js/globalThis) prev-fetch))))))

(defn with-mock-location!
  [loc-map f]
  (let [prev-loc (.-location js/globalThis)
        reloaded (atom false)
        loc #js {:href (:href loc-map "https://log.bunniesin.space/")
                 :origin (:origin loc-map "https://log.bunniesin.space")
                 :host (:host loc-map "log.bunniesin.space")
                 :hostname (:hostname loc-map "log.bunniesin.space")
                 :search (:search loc-map "")
                 :reload (fn [] (reset! reloaded true))}]
    (set! (.-location js/globalThis) loc)
    (try
      (f reloaded)
      (finally
        (set! (.-location js/globalThis) prev-loc)))))

(defn with-mock-location-async!
  [loc-map f]
  (let [prev-loc (.-location js/globalThis)
        reloaded (atom false)
        loc #js {:href (:href loc-map "https://log.bunniesin.space/")
                 :origin (:origin loc-map "https://log.bunniesin.space")
                 :host (:host loc-map "log.bunniesin.space")
                 :hostname (:hostname loc-map "log.bunniesin.space")
                 :search (:search loc-map "")
                 :reload (fn [] (reset! reloaded true))}]
    (set! (.-location js/globalThis) loc)
    (-> (js/Promise.resolve (f reloaded))
        (.finally (fn []
                    (set! (.-location js/globalThis) prev-loc))))))

(defn with-mock-alert! [f]
  (let [prev-alert (.-alert js/globalThis)
        alerts (atom [])]
    (set! (.-alert js/globalThis) (fn [msg] (swap! alerts conj msg)))
    (try
      (f alerts)
      (finally
        (set! (.-alert js/globalThis) prev-alert)))))

(defn make-mock-client
  "Creates a mock @atproto/lex Client recording `createRecord` and `uploadBlob` calls."
  [did & {:keys [create-record-fn upload-blob-fn]}]
  (let [calls (atom {:createRecord [] :uploadBlob []})]
    #js {:did did
         :calls calls
         :uploadBlob (fn [body encoding]
                       (swap! calls update :uploadBlob conj {:mime encoding :size (.-size body)})
                       (if upload-blob-fn
                         (upload-blob-fn body encoding)
                         (js/Promise.resolve
                          #js {:body #js {:blob #js {"$type" "blob"
                                                     "ref" #js {"$link" (str "bafkmock" (count (:uploadBlob @calls)))}
                                                     "mimeType" encoding
                                                     "size" (.-size body)}}})))
         :createRecord (fn [record rkey options]
                         (let [opts (js->clj (or options #js {}) :keywordize-keys true)]
                           (swap! calls update :createRecord conj
                                  (cond-> {:record (js->clj record :keywordize-keys true)
                                           :raw-record record
                                           :rkey rkey
                                           :repo (:repo opts)}
                                    (contains? opts :validate)
                                    (assoc :validate (:validate opts))))
                           (if create-record-fn
                             (create-record-fn record rkey options)
                             (js/Promise.resolve
                              #js {:body #js {:uri (str "at://" did "/" (aget record "$type") "/" rkey)
                                              :cid "bafyreibmockcid123"}}))))}))

(defn with-mock-atproto-deps!
  "Installs a mock `globalThis.BunnyLogDeps` (getSession/applyWrites) around `f`.
  The mocked `applyWrites` records request bodies into the passed mock client's
  `calls` atom; `apply-writes-fn` can override the response (return a rejected
  promise to simulate failure)."
  [{:keys [apply-writes-fn]} f]
  (let [prev-deps (aget js/globalThis "BunnyLogDeps")]
    (set! (.-BunnyLogDeps js/globalThis)
          #js {:getSession (fn [^js client]
                             (js/Promise.resolve #js {:body #js {:did (.-did client)
                                                                 :handle "mock.example"}}))
               :applyWrites (fn [^js client body]
                              (swap! (.-calls client) update :applyWrites conj (js->clj body :keywordize-keys true))
                              (if apply-writes-fn
                                (apply-writes-fn body)
                                (js/Promise.resolve #js {:body #js {:results #js []}})))})
    (-> (js/Promise.resolve (f))
        (.finally (fn []
                    (set! (.-BunnyLogDeps js/globalThis) prev-deps))))))
