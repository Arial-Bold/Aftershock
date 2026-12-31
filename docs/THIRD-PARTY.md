# What Aftershock uses

| What | Where | Licence |
|---|---|---|
| [FlatLaf](https://www.formdev.com/flatlaf/) 3.5.4, FormDev Software | `lib/flatlaf-3.5.4.jar` | Apache 2.0 (`licenses/Apache-2.0.txt`) |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) 1.27.1, IO 2.19.0, Lang 3.20.0 | `lib/commons-*.jar` | Apache 2.0 |
| [XZ for Java](https://tukaani.org/xz/java.html) 1.9, Lasse Collin and Igor Pavlov | `lib/xz-1.9.jar` | public domain |
| A Java runtime (Azul Zulu 17.0.17 in the app for Intel Macs, Amazon Corretto 17 in the others) | inside the apps that the build makes | GPL 2 with the Classpath Exception |

The source that Aftershock writes contains a decompilation of the Sony library functions that Disaster Report was built with (`library/`, `iop-system/`).
