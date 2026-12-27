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

(defn write-csv
  "output to a csv file using a collection of collections; cells that contain
   the separator, a double quote or a line break are quoted as in RFC 4180"
  [^java.io.Writer writer seq sep]
  (let [^String sep sep]
    (doseq [row seq]
      (let [line (StringBuilder.)]
        (reduce (fn [first? cell]
                  (when-not first?
                    (.append line sep))
                  (.append line ^String (quote-cell cell sep))
                  false)
                true
                row)
        ;; one empty cell: a blank line would be skipped when read
        (when (zero? (.length line))
          (.append line "\"\""))
        (.append line \newline)
        (.write writer (.toString line))))))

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
