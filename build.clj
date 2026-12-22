(ns build
  (:require [clojure.tools.build.api :as b]
            [deps-deploy.deps-deploy :as dd]))

(def lib 'com.github.clojure-finance/clojask-io)
(def version "1.0.10")
(def class-dir "target/classes")
(def jar-file (format "target/%s-%s.jar" (name lib) version))

(defn clean [_]
  (b/delete {:path "target"}))

(defn jar [_]
  (b/write-pom {:class-dir class-dir
                :lib lib
                :version version
                :scm {:url "https://github.com/clojure-finance/clojask-io"
                      :connection "scm:git:git://github.com/clojure-finance/clojask-io.git"
                      :developerConnection "scm:git:ssh://git@github.com/clojure-finance/clojask-io.git"
                      :tag (str "v" version)}
                :basis (b/create-basis {:project "deps.edn"})
                :src-dirs ["src"]
                :pom-data [[:licenses
                            [:license
                             [:name "MIT"]
                             [:url "https://github.com/clojure-finance/clojask-io/blob/main/LICENSE"]]]
                           [:description
                            "A Clojure library designed to extend the file support for Clojask. This library can also be used alone to read in and output dataset files."]
                           [:url
                            "https://clojure-finance.github.io/clojask-website"]]})
  (b/copy-dir {:src-dirs ["src"]
               :target-dir class-dir})
  (b/jar {:class-dir class-dir
          :jar-file jar-file}))

(defn deploy [_]
  (dd/deploy {:installer :remote
              :artifact jar-file
              :pom-file (b/pom-path {:lib lib
                                     :class-dir class-dir})}))
