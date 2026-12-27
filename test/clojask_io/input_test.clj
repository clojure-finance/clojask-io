(ns clojask-io.input-test
  (:require [clojure.test :refer :all]
            [clojure.java.io :as io]
            [clojask-io.input :as input]
            [clojask-io.output :as output])
  (:import [java.io BufferedReader File StringReader StringWriter]))

(defmacro ^:private with-temp-file
  "bind path to a temp file with the given suffix and content, deleted after body"
  [[path suffix content] & body]
  `(let [file# (File/createTempFile "clojask-io-test" ~suffix)
         ~path (.getPath file#)]
     (try
       (spit file# ~content)
       ~@body
       (finally
         (.delete file#)))))

(defmacro ^:private with-tracked-reader
  "bind closed? to an atom that turns true once a reader opened by io/reader closes"
  [[closed?] & body]
  `(let [~closed? (atom false)
         orig-reader# io/reader]
     (with-redefs [io/reader (fn [x# & opts#]
                               (let [r# (apply orig-reader# x# opts#)]
                                 (proxy [BufferedReader] [r#]
                                   (close []
                                     (reset! ~closed? true)
                                     (proxy-super close)))))]
       ~@body)))

(defn- write-rows
  [output rows]
  (let [w (StringWriter.)]
    (output w rows)
    (str w)))

(deftest closing-line-seq-closes-on-exhaustion
  (let [closed? (atom false)
        reader (proxy [BufferedReader] [(StringReader. "a,b\n1,2\n")]
                 (close []
                   (reset! closed? true)
                   (proxy-super close)))
        lines (#'input/closing-line-seq reader)]
    (is (= ["a,b" "1,2"] (doall lines)))
    (is @closed?)))

(deftest csv-local-closes-reader-when-fully-consumed
  (with-temp-file [path ".csv" "a,b\n1,2\n3,4\n"]
    (with-tracked-reader [closed?]
      (let [{:keys [data]} (input/csv-local path)]
        (is (= [["a" "b"] ["1" "2"] ["3" "4"]] (doall data)))
        (is @closed?)))))

(deftest csv-local-close-fn-closes-after-partial-consumption
  (with-temp-file [path ".csv" "a,b\n1,2\n3,4\n"]
    (with-tracked-reader [closed?]
      (let [{:keys [data close]} (input/csv-local path)]
        (is (= ["a" "b"] (first data)))
        (is (not @closed?))
        (close)
        (is @closed?)))))

(deftest close-fn-is-idempotent-after-exhaustion
  (with-temp-file [path ".csv" "a,b\n1,2\n"]
    (let [{:keys [data close]} (input/csv-local path)]
      (doall data)
      (is (nil? (close))))))

(deftest read-file-known-format-uses-format-separator-silently
  (with-temp-file [path ".csv" "a|b,c\n1|2,3\n"]
    (is (= "" (with-out-str
                (is (= [["a|b" "c"] ["1|2" "3"]] (vec (:data (input/read-file path))))))))))

(deftest read-file-explicit-sep-is-literal
  (with-temp-file [path ".csv" "a|b\n1|2\n"]
    (is (= [["a" "b"] ["1" "2"]] (vec (:data (input/read-file path :sep "|")))))))

(deftest read-file-dat-splits-on-runs-of-spaces
  (with-temp-file [path ".dat" "a  b   c\n1 2  3\n"]
    (let [{:keys [data output]} (input/read-file path :output true)]
      (is (= [["a" "b" "c"] ["1" "2" "3"]] (vec data)))
      (is (= "1 2\n" (write-rows output [["1" "2"]]))))))

(deftest read-file-unknown-format-infers-separator
  (with-temp-file [path ".foo" "a|b|c\n1|2|3\n"]
    (let [res (atom nil)]
      (is (re-find #"WARNING" (with-out-str (reset! res (input/read-file path :output true)))))
      (is (= [["a" "b" "c"] ["1" "2" "3"]] (vec (:data @res))))
      (is (= "x|y\n" (write-rows (:output @res) [["x" "y"]]))))))

(deftest read-file-wrap-keeps-values-shorter-than-two-wrappers
  (with-temp-file [path ".csv" "\"a\",\",\"\"\n"]
    (is (= [["a" "\"" ""]] (vec (:data (input/read-file path :wrap "\"")))))))

(defn- rows-of
  "The rows of a file with the given suffix and content."
  [suffix content & opts]
  (with-temp-file [path suffix content]
    (vec (:data (apply input/read-file path opts)))))

(deftest read-file-quoted-cells
  (testing "separators, doubled quotes and empty cells"
    (is (= [["name" "city"] ["Lee, Ann" "HK"]] (rows-of ".csv" "name,city\n\"Lee, Ann\",HK\n")))
    (is (= [["a" "say \"hi\", x" ""] ["" "\"" "b"]]
           (rows-of ".csv" "\"a\",\"say \"\"hi\"\", x\",\"\"\n\"\",\"\"\"\",b\n"))))
  (testing "line breaks, also blank lines and at the edges of a cell"
    (is (= [["1" "a\n\nb,c" "x"] ["2" "\n" "y"]] (rows-of ".csv" "1,\"a\n\nb,c\",x\r\n2,\"\r\n\",y"))))
  (testing "a quote inside a cell is an ordinary character"
    (is (= [["5\" pipe" "a\"b\""] ["ab" "c"]] (rows-of ".csv" "5\" pipe,a\"b\"\n\"a\"b,c\n"))))
  (testing "other separators"
    (is (= [["a\tb" "c"]] (rows-of ".tsv" "\"a\tb\"\tc\n")))
    (is (= [["a, b" "c" ""]] (rows-of ".txt" "\"a, b\", c, \n")))
    (is (= [["a  b" "c" "d"]] (rows-of ".dat" "\"a  b\"   c d\n")))
    (is (= [["a;b" "c"]] (rows-of ".csv" "\"a;b\"; c\n" :sep #"; *")))))

(deftest read-file-skips-blank-lines
  (is (= [["a" "b"] ["1" "2"] ["3" "4"]] (rows-of ".csv" "\na,b\n\n\r\n1,2\n3,4\n\n")))
  (is (= [["a"] [""] [" "]] (rows-of ".csv" "a\n\n\"\"\n \n")) "a quoted empty cell and a space are cells")
  (is (= [["a" "b"] ["1" "2"]] (rows-of ".csv" "'a','b'\n\n'1','2'\n\n" :wrap "'")))
  (is (= [["a"]] (rows-of ".csv" (str "a\n" (apply str (repeat 100000 "\n"))))) "however many")
  (is (= [] (rows-of ".csv" "") (rows-of ".csv" "\n\n"))))

(deftest read-file-skips-a-byte-order-mark
  (is (= [["a" "b"] ["1" "\uFEFF"]] (rows-of ".csv" "\uFEFFa,b\n1,\uFEFF\n")))
  (is (= [["a,b" "c"]] (rows-of ".csv" "\uFEFF\"a,b\",c\n")))
  (is (= [["a" "b"]] (rows-of ".csv" "\uFEFF'a','b'\n" :wrap "'")))
  (is (= [] (rows-of ".csv" "\uFEFF"))))

(deftest read-file-reports-an-unclosed-quote
  (is (thrown-with-msg? Exception #"never closed.*: 2,\"b" (rows-of ".csv" "1,a\n2,\"b\n3,c\n")))
  (with-redefs [input/max-quoted-size 100]
    (with-temp-file [path ".csv" (apply str "\"a\n" (repeat 1000 "bbbbbbbbb\n"))]
      (with-tracked-reader [closed?]
        (is (thrown-with-msg? Exception #"never closed" (first (:data (input/read-file path)))))
        (is (not @closed?) "stopped before the end of the file")))))

(deftest read-file-stays-lazy-with-quoted-cells
  (with-temp-file [path ".csv" "\"a\nb\",c\n1,2\n"]
    (with-tracked-reader [closed?]
      (let [{:keys [data close]} (input/read-file path)]
        (is (= ["a\nb" "c"] (first data)))
        (is (not @closed?))
        (close)
        (is @closed?)))))

(deftest written-rows-are-read-back
  (let [random (java.util.Random. 1)
        chars "ab \",;|\t\n香"
        cell #(apply str (repeatedly (.nextInt random 5) (fn [] (nth chars (.nextInt random (count chars))))))
        rows (vec (repeatedly 2000 #(vec (repeatedly (inc (.nextInt random 3)) cell))))]
    (doseq [sep ["," ", " "\t" ";" "|" "||"]]
      (testing (pr-str sep)
        (with-temp-file [path ".csv" (write-rows #(output/write-csv %1 %2 sep) rows)]
          (is (= rows (vec (:data (input/read-file path :sep sep))))))))))

(deftest read-file-rejects-excel-and-unsupported-formats
  (is (thrown-with-msg? Exception #"read-excel" (input/read-file "missing.xlsx")))
  (is (thrown-with-msg? Exception #"parquet is not supported" (input/read-file "missing.parquet"))))

(deftest read-excel-reports-size
  (with-temp-file [path ".xlsx" ""]
    (output/write-excel path "S" [["a" "b"] [1.0 2.0]])
    (let [res (input/read-excel path "S" :stat true)]
      (is (= [["a" "b"] [1.0 2.0]] (map vec (:data res))))
      (is (= (.length (io/file path)) (:size res)))
      (is (nil? ((:close res)))))))

(deftest literal-separators-split-like-regexes
  ;; separators that match one text only are split without a regex
  (doseq [[sep suffix] [["," ".csv"] ["|" ".csv"] ["||" ".csv"] [", " ".csv"] ["\t" ".tsv"] ["." ".csv"] ["\\E" ".csv"]]]
    (let [lines [["a" "b" "c"] ["" "" ""] ["1" "" "3"] ["x" "y" ""] ["only"]]
          text (apply str (map #(str (clojure.string/join sep %) "\n") lines))]
      (with-temp-file [path suffix text]
        (is (= lines (:data (input/read-file path :sep sep))) (pr-str sep)))))
  (testing "a regex is still a regex"
    (with-temp-file [path ".csv" "a1b22c\n,1\n"]
      (is (= [["a" "b" "c"] ["," ""]] (:data (input/read-file path :sep #"\d+"))))
      (is (= [["a1b22c"] ["" "1"]] (:data (input/read-file path :sep #","))))
      (is (= [["a" "b22c"] ["," ""]] (:data (input/read-file path :sep #"(?i)1")))))))
