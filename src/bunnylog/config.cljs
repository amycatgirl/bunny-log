(ns bunnylog.config)

;; Lexicon namespaces
(def collection "space.bunniesin.log.entry")
(def legacy-collection "space.bunniesin.micro.log")

;; service configuration
(def typeahead-provider "https://typeahead.waow.tech") ;; used for autocompletion on login
(def handle-resolver "https://slingshot.microcosm.blue")
(def default-preview-handle "bunniesin.space") ;; used to display the handle's name on home screen
(def default-preview-did "did:plc:gijpvbkdbr56kazbdjhfvb3d") ;; used to fetch entries on home screen
(def default-preview-pds "https://eurosky.social") ;; used to fetch entries on home screen (needs to match your account's host)
; (def blob-proxy "https://cdn.bsky.app") ;; used to display attachments securely
(def blob-proxy "https://porxie.dollware.net")

(def allowed-dids
  #{"did:plc:gijpvbkdbr56kazbdjhfvb3d"
    "did:plc:5xgmly2j6ak2v2edj75pszeg"}) ;; used to prevent access for other accounts

;; used to display account unauthorized page
(def instance-operator-handle "bunniesin.space")
(def instance-operator-contacts
  [{:type "stoat" :value "amybunnygirl#0122"}
   {:type "irc" :value "amybunny"}
   {:type "bluesky" :value "@bunniesin.space"}])
