(ns clojask-io.output
  (:require [clojure.string :as str]
            [clojask-io.core :refer :all]
            [dk.ative.docjure.spreadsheet :as ds]))

(defn- quote-cell
  "value as the text of a cell: in double quotes, with those inside doubled,
   if it could not be read back otherwise"
  ^String [value ^String sep]
  (let [^String text (str value)]
    ;; the first character of sep is enough: a| before || would read as ||
    (if (and (neg? (.indexOf text (int (.charAt sep 0))))
             (neg? (.indexOf text (int \")))
             (neg? (.indexOf text (int \newline)))
             (neg? (.indexOf text (int \return))))
      text
      (str "\"" (str/replace text "\"" "\"\"") "\""))))

(def ^:private flush-size
  "write-csv hands its text to the writer whenever it has more characters
   than this, so the rows of a long lazy sequence are not held in memory."
  8192)

(defn write-csv
  "output to a csv file using a collection of collections; cells that contain
   the separator, a double quote or a line break are quoted as in RFC 4180"
  [^java.io.Writer writer seq sep]
  (let [^String sep sep
        ;; one builder for all the rows: one per row grew several times
        text (StringBuilder. 256)]
    (doseq [row seq]
      (let [start (.length text)]
        (reduce (fn [first? cell]
                  (when-not first?
                    (.append text sep))
                  (.append text ^String (quote-cell cell sep))
                  false)
                true
                row)
        ;; one empty cell: a blank line would be skipped when read
        (when (= start (.length text))
          (.append text "\"\""))
        (.append text \newline)
        (when (< (long flush-size) (.length text))
          (.write writer (.toString text))
          (.setLength text 0))))
    (when (pos? (.length text))
      (.write writer (.toString text)))))

(defn write-excel
  "Create an excel file and write the vectors to it."
  [path sheet doc]
  (ds/save-workbook! path (ds/create-workbook sheet doc))
  nil)

;; ======  deprecated ======
(defn get-output-func
  "get the corresponding output function based on the file format"
  [format]
  (when-not (.contains excel-format format)
    (let [sep (get format-output-sep-map format ",")]
      (fn [wtr seq] (write-csv wtr seq sep)))))
