(ns clojask-io.output-test
  (:require [clojure.test :refer :all]
            [clojask-io.output :as output])
  (:import [java.io StringWriter]))

(defn- write-rows
  [output rows]
  (let [w (StringWriter.)]
    (output w rows)
    (str w)))

(deftest get-output-func-writes-the-format-separator
  (is (= "1,2\n" (write-rows (output/get-output-func "csv") [[1 2]])))
  (is (= "1\t2\n" (write-rows (output/get-output-func "tsv") [[1 2]])))
  (is (= "1 2\n" (write-rows (output/get-output-func "dat") [[1 2]])))
  (is (= "1,2\n" (write-rows (output/get-output-func nil) [[1 2]])))
  (is (= "1,2\n" (write-rows (output/get-output-func "foo") [[1 2]])))
  (is (nil? (output/get-output-func "xlsx"))))

(deftest write-csv-quotes-only-where-needed
  (is (= "\"Lee, Ann\",\"5\"\" pipe\",,1.5,New York\n"
         (write-rows (output/get-output-func "csv") [["Lee, Ann" "5\" pipe" nil 1.5 "New York"]])))
  (is (= "a,b\t\"c\nd\"\n" (write-rows (output/get-output-func "tsv") [["a,b" "c\nd"]]))))

(deftest write-csv-writes-many-rows-in-pieces
  (let [rows (for [i (range 5000)] [i (str "text " i) (when (odd? i) "a,b")])
        want (apply str (map (fn [[i text cell]] (str i "," text "," (when cell "\"a,b\"") "\n")) rows))
        writes (atom 0)
        w (proxy [StringWriter] []
            (write [text]
              (swap! writes inc)
              (let [^StringWriter this this] (proxy-super write ^String text))))]
    (is (= want (write-rows (output/get-output-func "csv") rows)))
    ((output/get-output-func "csv") w rows)
    (is (= want (str w)))
    (testing "not one write per row, and not all the text at once"
      (is (< 5 @writes 100))))
  (is (= "" (write-rows (output/get-output-func "csv") [])))
  (is (= "\"\"\n\"\"\n" (write-rows (output/get-output-func "csv") [[] [nil]]))))
