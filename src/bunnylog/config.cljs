(ns bunnylog.config)

;; instance configuration

(def collection "space.bunniesin.log.entry")
(def legacy-collection "space.bunniesin.micro.log")

(def typeahead-provider "https://typeahead.waow.tech")
(def default-preview-handle "bunniesin.space")
(def default-preview-did "did:plc:gijpvbkdbr56kazbdjhfvb3d")
;; (def default-preview-did "did:plc:5xgmly2j6ak2v2edj75pszeg")
(def default-preview-pds "https://eurosky.social")
;; (def default-preview-pds "https://jellybaby.us-east.host.bsky.network")

;; blob-serving proxy (Porxie); resolves DID, validates CID, CORS + range support
(def blob-proxy "https://porxie.dollware.net")

(def allowed-dids
  #{"did:plc:gijpvbkdbr56kazbdjhfvb3d"
    "did:plc:5xgmly2j6ak2v2edj75pszeg"})

(def instance-operator-handle "bunniesin.space")

(def instance-operator-contacts
  [{:type "stoat" :value "amybunnygirl#0122"}
   {:type "irc" :value "amybunny"}
   {:type "bluesky" :value "@bunniesin.space"}])
