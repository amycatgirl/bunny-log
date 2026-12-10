(ns bunnylog.richtext
  "Rich text as UTF-8 byte-offset facets over an entry's content.

  Formatting is written as markdown markers (`**bold**`, `*italic*` or `_italic_`,
  `~~struck~~`, `` `code` ``), following social.parfait.richtext.facet. The markers
  stay in the content, so other apps show the text as written; facets point at the
  words between them and are hidden when this app renders them. Links and mentions
  use Bluesky's facet features, so they also survive a crosspost."
  (:require [bunnylog.config :as config]
            [bunnylog.util :as util]
            [clojure.string :as str]))

(defn- escape-html [s]
  (-> (str/replace (str s) "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")
      (str/replace "'" "&#39;")))

(def ^:private parfait-ns "social.parfait.richtext.facet")
(def ^:private bsky-ns "app.bsky.richtext.facet")

(def ^:private bold-type (str parfait-ns "#bold"))
(def ^:private italic-type (str parfait-ns "#italic"))
(def ^:private strike-type (str parfait-ns "#strikethrough"))
(def ^:private code-type (str parfait-ns "#code"))
(def ^:private link-type (str bsky-ns "#link"))
(def ^:private mention-type (str bsky-ns "#mention"))

(def ^:private bsky-types #{link-type mention-type})
(def ^:private supported-types (into bsky-types [bold-type italic-type strike-type code-type]))

(defn- feature-type [kind]
  (case kind
    :bold bold-type
    :italic italic-type
    :strikethrough strike-type
    :code code-type))

;; ---------------------------------------------------------------------------
;; Offsets. Facets use UTF-8 byte offsets (as ATProto does), while JS strings and
;; regexes use UTF-16 indices. `byte-bounds` maps between the two at code points.
;; ---------------------------------------------------------------------------

(def ^:private text-encoder (js/TextEncoder.))

(defn- utf8-length [s]
  (.-length (.encode text-encoder (str s))))

(defn- byte-bounds
  "Vector of [utf16-index utf8-byte-index] pairs, one per code point, plus the end."
  [s]
  (let [code-points (js/Array.from s)]
    (loop [i 0 ci 0 bi 0 acc [[0 0]]]
      (if (< i (.-length code-points))
        (let [cp (aget code-points i)
              nci (+ ci (count cp))
              nbi (+ bi (utf8-length cp))]
          (recur (inc i) nci nbi (conj acc [nci nbi])))
        acc))))

(defn- find-bound
  "Binary-searches sorted `bounds` for the last entry with `(<= (key-fn entry) target)`."
  [bounds key-fn target]
  (loop [lo 0 hi (dec (count bounds))]
    (if (< lo hi)
      (let [mid (quot (+ lo hi 1) 2)]
        (if (<= (key-fn (nth bounds mid)) target)
          (recur mid hi)
          (recur lo (dec mid))))
      (nth bounds lo))))

(defn- char->byte [bounds i]
  (let [[ci bi] (find-bound bounds first (max 0 i))]
    (+ bi (- (max 0 i) ci))))

(defn- byte->char [bounds b]
  (first (find-bound bounds second (max 0 b))))

;; ---------------------------------------------------------------------------
;; Parsing
;; ---------------------------------------------------------------------------

(def ^:private hidden "\u0000")

(defn- char-array [s] (.split s ""))

(defn- mask-range! [chars from to]
  (loop [i from]
    (when (< i to)
      (aset chars i hidden)
      (recur (inc i)))))

(defn- matches [re s]
  (mapv (fn [m] {:start (.-index m) :value (aget m 0) :m m})
        (js/Array.from (.matchAll s re))))

(def ^:private code-pattern "`([^`\\n]+)`")
(def ^:private link-pattern "\\bhttps?://[^\\s<>`]+")
(def ^:private mention-pattern
  "(^|[^\\w@])@(did:[a-z0-9:.]+|[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?)+)")

(def ^:private format-passes
  [{:kind :bold :marker "**" :pattern "\\*\\*([^*\\n](?:[^\\n]*?[^*\\n])?)\\*\\*"}
   {:kind :strikethrough :marker "~~" :pattern "~~([^~\\n](?:[^\\n]*?[^~\\n])?)~~"}
   {:kind :italic :marker "*" :pattern "\\*([^*\\s](?:[^\\n]*?[^*\\s])?)\\*"}
   {:kind :italic :marker "_" :pattern "_([^_\\s](?:[^\\n]*?[^_\\s])?)_"}])

(defn- code-spans [s]
  (->> (matches (js/RegExp. code-pattern "g") s)
       (keep (fn [{:keys [m]}]
               (let [inner (aget m 1)]
                 (when (pos? (count (str/trim inner)))
                   {:from (inc (.-index m))
                    :to (+ (.-index m) 1 (count inner))
                    :feature {"$type" code-type}}))))
       vec))

(defn- valid-url? [s]
  (try
    (let [url (js/URL. s)]
      (contains? #{"http:" "https:"} (.-protocol url)))
    (catch :default _ false)))

(defn- link-spans [s]
  (->> (matches (js/RegExp. link-pattern "g") s)
       (keep (fn [{:keys [start value]}]
               (let [url (str/replace value #"[.,;:!?)\]}'\"`*~]+$" "")
                     end (+ start (count url))]
                 (when (valid-url? url)
                   {:from start
                    :to end
                    :feature {"$type" link-type "uri" url}}))))
       vec))

(defn- mention-candidates [s]
  (->> (matches (js/RegExp. mention-pattern "g") s)
       (mapv (fn [{:keys [start m]}]
               (let [prefix (aget m 1)
                     handle (aget m 2)
                     from (+ start (count prefix))]
                 {:from from
                  :to (+ from 1 (count handle))
                  :handle handle
                  :did (when (str/starts-with? handle "did:") handle)})))))

(defn- resolve-mention [candidate]
  (let [{:keys [from to handle did]} candidate
        resolved (if did
                   (js/Promise.resolve did)
                   (-> (js/fetch (util/make-xrpc "com.atproto.identity.resolveHandle"
                                                 {:handle handle}
                                                 config/handle-resolver))
                       (.then (fn [response]
                                (if (.-ok response)
                                  (.json response)
                                  (js/Promise.reject (str "lookup failed for " handle)))))
                       (.then (fn [^js data] (.-did data)))))]
    (-> resolved
        (.then (fn [found]
                 (when (and (string? found) (pos? (count found)))
                   {:from from :to to
                    :feature {"$type" mention-type "did" found}})))
        (.catch (fn [error]
                  (js/console.warn "[RICHTEXT]" "Could not resolve mention" handle error)
                  nil)))))

(defn- wordish? [c]
  (boolean (and c (re-matches #"[A-Za-z0-9]" (str c)))))

(defn- boundary-ok? [chars from to marker]
  (let [before (when (pos? from) (aget chars (dec from)))
        after (when (< to (alength chars)) (aget chars to))
        edge (first marker)]
    (and (not (wordish? before))
         (not (wordish? after))
         (not= before edge)
         (not= after edge))))

(defn- conflicts? [spans from-marker to-marker from to]
  (boolean (some (fn [span]
                   (let [s (:from span) e (:to span)]
                     (and (< s to-marker)
                          (< from-marker e)
                          (not (and (<= from s) (<= e to))))))
                 spans)))

(defn- format-spans
  "Finds formatting in `text`. Code, links and mentions are masked first; a
  formatting span may hold one whole, but never partly overlap one."
  [text base-spans]
  (let [chars (char-array text)
        _ (doseq [span base-spans]
            (mask-range! chars (:from span) (:to span)))
        spans (atom (vec base-spans))
        formats (atom [])]
    (doseq [{:keys [kind marker pattern]} format-passes]
      (let [masked (.join chars "")
            re (js/RegExp. pattern "g")]
        (doseq [{:keys [m]} (matches re masked)]
          (let [from-marker (.-index m)
                inner (aget m 1)
                from (+ from-marker (count marker))
                to (+ from (count inner))
                to-marker (+ from-marker (count (aget m 0)))]
            (when (and (pos? (count inner))
                       (boundary-ok? chars from-marker to-marker marker)
                       (not (conflicts? @spans from-marker to-marker from to)))
              (let [span {:from from :to to
                          :feature {"$type" (feature-type kind)}}]
                (swap! spans conj span)
                (swap! formats conj span))
              (mask-range! chars from-marker from)
              (mask-range! chars to to-marker))))))
    @formats))

(defn- inside-any? [containers span]
  (some (fn [container]
          (and (<= (:from container) (:from span))
               (<= (:to span) (:to container))))
        containers))

(defn- span->facet [bounds {:keys [from to feature]}]
  {"index" {"byteStart" (char->byte bounds from)
            "byteEnd" (char->byte bounds to)}
   "features" [feature]})

(defn parse
  "Parses rich text markers in `content`. Returns a Promise of
  {:text <content> :facets <facets>}. The markers stay in the text, as in parfait."
  [content]
  (let [text (or content "")
        bounds (byte-bounds text)
        codes (code-spans text)
        links (remove #(inside-any? codes %) (link-spans text))
        mentions (remove #(inside-any? (concat codes links) %) (mention-candidates text))
        formats (format-spans text (concat codes links mentions))]
    (-> (js/Promise.all (to-array (mapv resolve-mention mentions)))
        (.then (fn [resolved]
                 {:text text
                  :facets (->> (concat codes links formats (remove nil? (array-seq resolved)))
                               (sort-by (juxt :from :to))
                               (mapv #(span->facet bounds %)))})))))

;; ---------------------------------------------------------------------------
;; Rendering
;; ---------------------------------------------------------------------------

(def ^:private markers
  {bold-type ["**"]
   italic-type ["*" "_"]
   strike-type ["~~"]
   code-type ["`"]})

(defn- marker-around [text from to marker]
  (let [n (count marker)]
    (when (and (>= from n)
               (<= (+ to n) (count text))
               (= (subs text (- from n) from) marker)
               (= (subs text to (+ to n)) marker))
      marker)))

(defn- hidden-ranges
  "The marker pairs surrounding formatting facets, which are not shown."
  [text spans]
  (->> spans
       (mapcat (fn [{:keys [from to feature]}]
                 (when-let [marker (some #(marker-around text from to %)
                                         (get markers (get feature "$type")))]
                   (let [n (count marker)]
                     [[(- from n) from] [to (+ to n)]]))))
       vec))

(defn- facet-spans [bounds total facets]
  (->> facets
       (mapcat (fn [facet]
                 (let [index (or (get facet "index") {})
                       from (byte->char bounds (or (get index "byteStart") 0))
                       to (byte->char bounds (or (get index "byteEnd") 0))]
                   (when (and (< from to) (<= to total))
                     (for [feature (get facet "features" [])
                           :when (contains? supported-types (get feature "$type"))]
                       {:from from :to to :feature feature})))))
       (sort-by (juxt :from :to))))

(def ^:private format-tags
  {bold-type "strong"
   italic-type "em"
   strike-type "del"
   code-type "code"})

(defn- wrap-feature [feature html]
  (let [type (get feature "$type")]
    (if-let [tag (get format-tags type)]
      (str "<" tag ">" html "</" tag ">")
      (cond
        (= type link-type)
        (let [uri (str (get feature "uri"))]
          (if (valid-url? uri)
            (str "<a href=\"" (escape-html uri)
                 "\" target=\"_blank\" rel=\"noopener noreferrer\">" html "</a>")
            html))

        (= type mention-type)
        (str "<a href=\"https://bsky.app/profile/"
             (escape-html (str (get feature "did"))) "\">" html "</a>")

        :else html))))

(defn- inline-html
  "Escapes a piece of text and wraps its links and mentions."
  [text spans]
  (reduce (fn [html span] (wrap-feature (:feature span) html))
          (escape-html text)
          (filter #(contains? bsky-types (get-in % [:feature "$type"])) spans)))

(defn- format-types [spans]
  (set (map #(get-in % [:feature "$type"])
            (remove #(contains? bsky-types (get-in % [:feature "$type"])) spans))))

(defn- wrap-formats [html types]
  (reduce (fn [h type] (wrap-feature {"$type" type} h))
          html
          (sort types)))

(defn render-html
  "Renders `content` with its facets as a paragraph-wrapped HTML string. Text is
  escaped, so unlike the legacy raw-HTML path this is safe to inject."
  [content facets]
  (let [text (or content "")
        total (count text)
        bounds (byte-bounds text)
        spans (facet-spans bounds total facets)
        hidden (hidden-ranges text spans)
        cuts (->> (concat [0 total]
                          (mapcat (juxt :from :to) spans)
                          (mapcat identity hidden))
                  distinct sort vec)
        pieces (->> (partition 2 1 cuts)
                    (remove (fn [[from to]]
                              (some (fn [[h-from h-to]]
                                      (and (<= h-from from) (<= to h-to)))
                                    hidden)))
                    (map (fn [[from to]]
                           (let [active (filter #(and (<= (:from %) from)
                                                      (<= to (:to %)))
                                                spans)]
                             {:from from :to to
                              :html (inline-html (subs text from to) active)
                              :formats (format-types active)}))))
        ;; One tag per continuous run of the same formatting, even where a
        ;; nested link or mention cuts the run into several text chunks.
        merged (reduce (fn [acc piece]
                         (let [prev (peek acc)]
                           (if (and prev
                                    (= (:to prev) (:from piece))
                                    (= (:formats prev) (:formats piece)))
                             (-> acc
                                 pop
                                 (conj (-> prev
                                           (update :to max (:to piece))
                                           (update :html str (:html piece)))))
                             (conj acc piece))))
                       [] pieces)]
    (str "<p>"
         (-> (str/join "" (map #(wrap-formats (:html %) (:formats %)) merged))
             (str/replace "\r\n" "\n")
             (str/replace "\n\r" "\n")
             (str/replace "\r" "\n")
             (str/replace "\n\n" "</p><p>")
             (str/replace "\n" "<br />"))
         "</p>")))

;; ---------------------------------------------------------------------------
;; Crossposting
;; ---------------------------------------------------------------------------

(defn bsky-facets
  "Keeps only the features Bluesky understands; formatting is dropped."
  [facets]
  (->> facets
       (map (fn [facet]
              (assoc facet "features"
                     (filterv #(contains? bsky-types (get % "$type"))
                              (get facet "features" [])))))
       (filterv #(seq (get % "features")))))

(defn fit-facets
  "Drops facets that would point past the end of a truncated crosspost."
  [facets text]
  (let [limit (utf8-length (or text ""))]
    (filterv #(<= (get-in % ["index" "byteEnd"] 0) limit) facets)))
