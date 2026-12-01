(ns bunnylog.migration
  (:require [bunnylog.config :as config]
            [bunnylog.util :as util]))

(defn should-migrate?
  "Checks if `target` is eligible for the one-time lexicon namespace migration."
  [target]
  (-> (js/fetch (util/make-xrpc "com.atproto.repo.describeRepo" {:repo target}))
      (.then (fn [response] (.json response)))
      (.then (fn [^js data]
               (boolean (some #{config/legacy-collection}
                              (array-seq (.-collections data))))))))

(defn- retry
  "Calls `f` again with exponential backoff when it rejects."
  ([f] (retry f {}))
  ([f {:keys [initial-delay max-attempts]
       :or {initial-delay 200 max-attempts 10}}]
   (letfn [(attempt [n]
             (-> (f)
                 (.catch (fn [error]
                           (if (>= n max-attempts)
                             (throw error)
                             (js/Promise.
                              (fn [resolve]
                                (let [backoff (* initial-delay (js/Math.pow 2 (dec n)))
                                      jitter (* (js/Math.random) initial-delay)]
                                  (js/setTimeout #(resolve (attempt (inc n)))
                                                 (+ backoff jitter))))))))))]
     (attempt 1))))

(defn- list-page [target cursor]
  (letfn [(next-page []
            (-> (js/fetch (util/make-xrpc "com.atproto.repo.listRecords"
                                          {:repo target
                                           :collection config/legacy-collection
                                           :cursor cursor}))
                (.then (fn [response]
                         (if (.-ok response)
                           (.json response)
                           ;; technically recursive, but it is not
                           (retry next-page))))))]
    (next-page)))

(defn query-all-records-to-be-migrated [target]
  (let [records (atom [])]
    (letfn [(step [cursor]
              (-> (list-page target cursor)
                  (.then (fn [^js page]
                           (doseq [^js record (array-seq (.-records page))]
                             (swap! records conj
                                    {:rkey (:rkey (util/aturi-parts (.-uri record)))
                                     :value (js->clj (.-value record) :keywordize-keys true)}))
                           (let [next-cursor (.-cursor page)]
                             (if (some? next-cursor)
                               (step next-cursor)
                               @records))))))]
      (step nil))))

(defn- apply-writes! [^js agent writes]
  (.applyWrites (.-repo (.-atproto (.-com agent)))
                (clj->js {:repo (.-did agent)
                          :writes writes
                          :validate false})))

(defn migrate-records-to-new-lexicon
  "Moves all records from the legacy lexicon namespace to the current one."
  ([agent target] (migrate-records-to-new-lexicon agent target 50))
  ([agent target batch-size]
   (-> (query-all-records-to-be-migrated target)
       (.then
        (fn [records]
          (js/console.info "[MIGRATION]" "Records to be migrated:" (count records))

          (reduce
           (fn [promise [batch-number batch]]
             (.then
              promise
              (fn [_]
                (let [creates (mapv (fn [{:keys [rkey value]}]
                                      {"$type" "com.atproto.repo.applyWrites#create"
                                       "collection" config/collection
                                       "rkey" rkey
                                       "value" (assoc value "$type" config/collection)})
                                    batch)
                      deletes (mapv (fn [{:keys [rkey]}]
                                      {"$type" "com.atproto.repo.applyWrites#delete"
                                       "collection" config/legacy-collection
                                       "rkey" rkey})
                                    batch)]
                  (-> (apply-writes! agent creates)
                      (.then
                       (fn [^js response]
                         (when-not (.-success response)
                           (throw (js/Error.
                                   (str "failed to create records: "
                                        (js/JSON.stringify response)))))
                         (js/console.info "[MIGRATION]"
                                          (str "Created " (count creates) " records."))
                         (apply-writes! agent deletes)))
                      (.then
                       (fn [^js response]
                         (when-not (.-success response)
                           (throw (js/Error.
                                   (str "failed to delete old records: "
                                        (js/JSON.stringify response)))))
                         (js/console.info "[MIGRATION]"
                                          (str "Deleted " (count deletes) " old records."))
                         (js/console.info "[MIGRATION]"
                                          (str "Batch " batch-number
                                               " was migrated without issue.")))))))))
           (js/Promise.resolve nil)
           (map-indexed (fn [index batch] [(inc index) batch])
                        (partition-all batch-size records)))))
       (.then (fn [_]
                (js/console.info "[MIGRATION]" "All batches were migrated successfully.")
                true)))))

