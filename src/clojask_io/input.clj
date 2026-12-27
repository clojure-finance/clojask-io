(ns clojask-io.input
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojask-io.output :refer :all]
            [clojask-io.core :refer :all]
            [clojask-io.delimiter]
            [dk.ative.docjure.spreadsheet :as excel])
  (:import [java.util.regex Matcher Pattern]))

(defn- get-online-size
  "get the size of the response file, nil if the server does not report it"
  [url]
  (try
    (let [conn (.openConnection (.toURL (java.net.URI. url)))]
      (try
        (let [size (.getContentLengthLong conn)]
          (when-not (neg? size) size))
        (finally
          (when (instance? java.net.HttpURLConnection conn)
            (.disconnect ^java.net.HttpURLConnection conn)))))
    (catch Exception e nil)))

(defn- get-local-size
  [path]
  (.length (io/file path)))

(defn- skip-byte-order-mark
  "Skip the mark that Excel, among others, puts at the start of a UTF-8 file,
   so that it does not end up in the first cell."
  [^java.io.BufferedReader reader]
  (.mark reader 1)
  (when-not (= 0xFEFF (.read reader))
    (.reset reader)))

(defn- closing-line-seq
  "like line-seq, but closes the reader when the sequence is fully consumed"
  [^java.io.BufferedReader reader]
  (lazy-seq
   (if-let [line (.readLine reader)]
     (cons line (closing-line-seq reader))
     (do (.close reader) nil))))

(def ^:private max-quoted-size
  "How many characters a quoted cell may have. Without a limit, a quote that
   is never closed would read the rest of a large file into memory."
  10000000)

(defn- quoted-cell
  "Read the quoted cell that starts at index start of the first of lines; it
   may continue on the following ones. Returns its text, the lines from the
   one it ends on, and the index after its closing quote."
  [lines start]
  (let [cell (StringBuilder.)
        first-line (first lines)]
    (loop [lines lines
           start (inc start)]
      (let [^String line (first lines)]
        (when (or (nil? line) (> (.length cell) max-quoted-size))
          (throw (Exception. (str "ERROR: A quoted cell is never closed. It starts on the line: "
                                  (subs first-line 0 (min 200 (count first-line)))))))
        (let [end (.indexOf line "\"" (int start))]
          (cond
            (neg? end)
            (do (.append cell line (int start) (.length line))
                (.append cell "\n")
                (recur (rest lines) 0))

            ;; a doubled quote stands for one quote
            (= \" (get line (inc end)))
            (do (.append cell line (int start) (int (inc end)))
                (recur lines (+ end 2)))

            :else
            (do (.append cell line (int start) (int end))
                [(str cell) lines (inc end)])))))))

(defn- find-separator
  "Move matcher to the first separator at or after index start that is not
   empty; false if there is none."
  [^Matcher matcher start]
  (cond
    (not (.find matcher (int start))) false
    (< (.start matcher) (.end matcher)) true
    (< (.end matcher) (.regionEnd matcher)) (recur matcher (inc (.end matcher)))
    :else false))

(defn- parse-row
  "Read one row from the start of lines. Returns the row and the lines after
   it."
  [lines sep]
  (loop [lines lines
         start 0
         row []]
    (let [[text lines start] (if (= \" (get (first lines) start))
                               (quoted-cell lines start)
                               ["" lines start])
          line (first lines)
          matcher (re-matcher sep line)
          found? (find-separator matcher start)
          row (conj row (str text (subs line start (if found? (.start matcher) (count line)))))]
      (if found?
        (recur lines (.end matcher) row)
        [row (rest lines)]))))

(defn- literal-text
  "The text that the regex sep matches if it can match nothing else, such as
   a quoted pattern or one without special characters; else nil."
  [^Pattern sep]
  (let [pattern (.pattern sep)]
    (when (zero? (.flags sep))
      (cond
        (re-matches #"[^\\\[\](){}.*+?^$|]+" pattern)
        pattern

        (and (str/starts-with? pattern "\\Q")
             (str/ends-with? pattern "\\E")
             (< 4 (count pattern))
             (not (str/includes? (subs pattern 2 (- (count pattern) 2)) "\\E")))
        (subs pattern 2 (- (count pattern) 2))))))

(defn- split-literal
  "line split at every sep, like (str/split line pattern -1) for a pattern
   that matches just sep, without the cost of a regex."
  [^String line ^String sep]
  (let [width (.length sep)
        cells (java.util.ArrayList. 16)]
    (loop [start 0]
      (let [end (.indexOf line sep (int start))]
        (if (neg? end)
          (.add cells (.substring line (int start)))
          (do (.add cells (.substring line (int start) (int end)))
              (recur (+ end width))))))
    (clojure.lang.LazilyPersistentVector/createOwning (.toArray cells))))

(defn- parse-rows
  "The rows in lines, lazily. Cells are separated by the regex sep; one that
   starts with a double quote is read as in RFC 4180. Blank lines between
   rows are skipped. literal is the text that sep matches if it matches
   nothing else (see literal-text), else nil."
  [lines ^Pattern sep ^String literal]
  (lazy-seq
   (when-let [lines (seq lines)]
     (let [^String line (first lines)]
       (cond
         (.isEmpty line)
         (parse-rows (rest lines) sep literal)

         (neg? (.indexOf line "\""))
         (cons (if literal (split-literal line literal) (str/split line sep -1))
               (parse-rows (rest lines) sep literal))

         :else
         (let [[row lines] (parse-row lines sep)]
           (cons row (parse-rows lines sep literal))))))))

(defn csv-local
  "read in a local csv dataset\n
   :data is lazy; the underlying reader closes itself when :data is fully
   consumed, and :close closes it early if consumption stops before the end"
  [path & {:keys [sep stat wrap] :or {sep #"," stat false wrap nil}}]
  (let [sep (if (string? sep) (clojask-io.delimiter/format-delimiter sep) sep)
        reader (doto (io/reader path) skip-byte-order-mark)
        data (closing-line-seq reader)
        data (if (= wrap nil)
               (parse-rows data sep (literal-text sep))
               (let [wrap-len (count wrap)]
                 (map #(mapv
                        (fn [value]
                          (if (and (>= (count value) (* 2 wrap-len))
                                   (str/starts-with? value wrap)
                                   (str/ends-with? value wrap))
                            (subs value wrap-len (- (count value) wrap-len))
                            value))
                        (str/split % sep -1))
                      (remove #{""} data))))
        res {:clojask-io true :path path :data data :close (fn [] (.close reader))}]
    (if stat
      (assoc res :size (get-local-size path))
      res)))

(defn csv-online
  [path & {:keys [sep stat wrap] :or {sep #"," stat false wrap nil}}]
  (let [data (csv-local path :sep sep :stat false :wrap wrap)]
    (if stat
      (assoc data :size (get-online-size path))
      data)))

(defn- is-online
  [path]
  (or (str/starts-with? path "https://") (str/starts-with? path "http://")))

(defn read-file
  "Lazily read a dataset file (csv, txt, dat, tsv, tab) as a sequence of row vectors.\n
   The separator is :sep if given, else the default of the format, else
   inferred from the file content, else \",\""
  [path & {:keys [sep format stat wrap output] :or {sep nil format nil stat false wrap nil output false}}]
  (let [format (or format (infer-format path))]
    (cond
      (.contains ["parquet" "dta"] format)
      (throw (Exception. (str "ERROR: The file format " format " is not supported.")))

      (.contains excel-format format)
      (throw (Exception. (str "ERROR: The file format " format " is not supported. Please try using function read-excel.")))

      :else
      (let [sep (or sep (get format-sep-map format) (clojask-io.delimiter/get-delimiter path) ",")
            _ (when-not (.contains gen-format format)
                (println (str "WARNING: The format of the file cannot be inferred. Reading it as csv with separator " (pr-str sep))))
            res (if (is-online path)
                  (csv-online path :sep sep :stat stat :wrap wrap)
                  (csv-local path :sep sep :stat stat :wrap wrap))]
        (if output
          (let [out-sep (if (string? sep) sep (get format-output-sep-map format ","))]
            (assoc res :output (fn [wtr seq] (write-csv wtr seq out-sep))))
          res)))))

(defn excel-local
  [path sheet stat]
  (let [data (->> (excel/load-workbook path)
                  (excel/select-sheet sheet)
                  (excel/row-seq)
                  (remove nil?)
                  (map excel/cell-seq)
                  (map #(map excel/read-cell %)))
        res {:clojask-io true :path path :data data :close (fn [] nil)}]
    (if stat
      (assoc res :size (get-local-size path))
      res)))

(defn excel-online
  [path sheet stat]
  (let [data (with-open [stream (io/input-stream path)]
               (->> (excel/load-workbook stream)
                    (excel/select-sheet sheet)
                    (excel/row-seq)
                    (remove nil?)
                    (map excel/cell-seq)
                    (map #(map excel/read-cell %))))
        res {:clojask-io true :path path :data data :close (fn [] nil)}]
    (if stat
      (assoc res :size (get-online-size path))
      res)))

(defn read-excel
  "Read an excel sheet as a sequence of rows; the whole workbook is loaded into memory.\n
   More specified input can be found in https://github.com/mjul/docjure ."
  [path sheet & {:keys [stat] :or {stat false}}]
  (if (is-online path)
    (excel-online path sheet stat)
    (excel-local path sheet stat)))
