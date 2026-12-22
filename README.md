# Clojask-io

A Clojure library designed to extend the file support for [Clojask](https://github.com/clojure-finance/clojask). This library can also be used alone to read in and output dataset files.

## Installation

Available on Clojars: [![Clojars Project](https://img.shields.io/clojars/v/com.github.clojure-finance/clojask-io.svg)](https://clojars.org/com.github.clojure-finance/clojask-io)

Leiningen:

```clojure
[com.github.clojure-finance/clojask-io "1.0.10"]
```

deps.edn:

```clojure
com.github.clojure-finance/clojask-io {:mvn/version "1.0.10"}
```

## Usage

```clojure
(require '[clojask-io.input :as input])

;; :data is a lazy sequence of row vectors; the underlying reader closes
;; itself when :data is fully consumed
(let [{:keys [data]} (input/read-file "data.csv")]
  (doseq [row data]
    (println row)))

;; if you stop before the end of the file, call :close to release the reader;
;; :close is always present and safe to call more than once
(let [{:keys [data close]} (input/read-file "data.csv")]
  (let [header (first data)]
    (close)
    header))
```

## APIs

### NS: clojask-io.core

#### `supports`

Check if this library supports to read and write this format of file.

| Argument | Type   | Function                                                     | Remarks |
| -------- | ------ | ------------------------------------------------------------ | ------- |
| `format` | String | Indicates the format of type, e.g. "csv", "xls", "txt", etc. | `nil` (unknown format) counts as supported: it is read as csv |

**Return**

Boolean

<br>

#### `infer-format`

Infer the file format from the path (the substring after the last `.` of the file name).

| Argument | Type   | Function                                                     | Remarks                                                      |
| -------- | ------ | ------------------------------------------------------------ | ------------------------------------------------------------ |
| `path`   | String | Indicates where to find the file (either on local machine or online) | - For local files, absolute / relative path of the file<br />- For online resources, url of the resources |

**Return**

String, such as "csv", "xls" (`nil` if fails to infer)

-----

### NS: clojask-io.input

#### `read-file`

Read in a file as lazy sequence. Optionally, provide size of the file, corresponding output functions.

*Supported file types: **csv, txt, dat, tsv, tab**. The file size can be larger than memory.* 

| Argument   | Type                                     | Function                                                     | Remarks                                                      |
| ---------- | ---------------------------------------- | ------------------------------------------------------------ | ------------------------------------------------------------ |
| `path`     | String                                   | Indicates where to find the file (either on local machine or online) | - For local files, absolute / relative path of the file<br/>- For online resources, url of the resources |
| [`format`] | String                                   | The format of the file                                       | Will be inferred from the path suffix if not provided. Will imply the separator (`sep`) based on pre-setting. |
| [`sep`]    | String / java.util.regex.Pattern (regex) | The separator of each row of the dataset file                | A String is matched literally, a Pattern as a regex. If not provided: the default of the format (csv `","`, txt `", "`, dat one or more spaces, tsv / tab `"\t"`); for other formats it is inferred from the first 1000 lines, falling back to `","`. |
| [`wrap`]   | String                                   | Wrapper of each value                                        | Sometimes, the file will wrap each value some punctuations, e.g `""` / `''`. Can remove them automatically by setting this argument. Does not support asymmetric wrappers. Not needed for double-quoted cells (see below); with it, lines are split at every separator, also inside the wrappers. |
| [`stat`]   | Boolean                                  | Whether to get the size of the file                          | If true, the return value will add a :size key-value pair in unit of bytes. Size value will be `nil` if cannot be retrieved. |
| [`output`] | Boolean                                  | Whether to also return the corresponding output function     | If true, the return value will add a :output key-value pair. The output function writes with the same separator (a regex separator writes `","`, or one space for dat). |

**Return**

{:data `a lazy sequence of vectors representing each row` :close `0-arity function that closes the underlying reader (only needed if :data is not fully consumed; consuming :data to the end closes it automatically)` [:size `the size in byte`] [:output `output function`]}

Blank lines are skipped, and so is a byte order mark at the start of the file, which Excel writes for "CSV UTF-8".

**Quoted cells**

A cell that starts with a double quote is read as in [RFC 4180](https://www.rfc-editor.org/rfc/rfc4180): it ends at the next single double quote, can contain separators and line breaks (read as `\n`), and `""` in it stands for one `"`. The surrounding quotes are not part of the value. A quote further on in a cell is an ordinary character. A quoted cell that is never closed, or longer than 10 million characters, throws an exception.

```clojure
;; name,city
;; "Lee, Ann",HK
(:data (input/read-file "data.csv"))
;; (["name" "city"] ["Lee, Ann" "HK"])
```


#### `read-excel`

Read in an excel file as a sequence of rows (loaded eagerly, unlike `read-file`). Optionally, provide size of the file.

*A simplified wrapper function of [Docjure](https://github.com/mjul/docjure). The excel file should be smaller than memory size.* 

| Argument | Type    | Function                                                     | Remarks                                                      |
| -------- | ------- | ------------------------------------------------------------ | ------------------------------------------------------------ |
| `path`   | String  | Indicates where to find the file (either on local machine or online) | - For local files, absolute / relative path of the file<br />- For online resources, url of the resources |
| `sheet`  | String  | Name of the sheet                                            |                                                              |
| [`stat`] | Boolean | Whether to get the size of the file                          | If true, the return value will add a :size key-value pair in unit of bytes. Size value will be `nil` if cannot be retrieved. |

**Return**

{:data `a sequence of sequences representing each row (the whole sheet is loaded into memory)` :close `0-arity no-op function (excel files are read eagerly; present for interface uniformity with read-file)` [:size `the size in byte`]}

----

### NS: clojask-io.output

#### `write-csv`

Synchronously write a collection of collections to a csv-like file. A cell that contains a double quote, a line break or the (first character of the) separator is written in double quotes, with the quotes in it doubled, so `read-file` reads the same value back. A row of one empty cell is written as `""`, since blank lines are skipped when reading.

| Argument    | Type                     | Function                                     | Remarks                                                      |
| ----------- | ------------------------ | -------------------------------------------- | ------------------------------------------------------------ |
| `writer`    | `java.io.BufferedWriter` | The writer initialized to the output file    |                                                              |
| `sequence`  | Collection               | The output content                           | Should be a two-dimensional collection                       |
| `separator` | String                   | The separator between values in the same row |                                                              |

**Return**

`nil`

<br>

#### `write-excel`

Synchronously write a collection of collections to an excel file.

*A simplified wrapper function of [Docjure](https://github.com/mjul/docjure).*

| Argument   | Type       | Function                          | Remarks                                       |
| ---------- | ---------- | --------------------------------- | --------------------------------------------- |
| `path`     | String     | Indicates the path of output file | Absolute / relative path of local file system |
| `sheet`    | String     | Name of the sheet                 |                                               |
| `sequence` | Collection | The output content                | Should be a two-dimensional collection        |

**Return**

`nil`

-----------------------

Copyright © 2022-2026 Matthias Buehlmaier
