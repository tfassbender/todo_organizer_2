# R8 rules for the release build (minified). Libraries bring their own consumer rules; only what they miss
# is kept here. Check every change with a release build on a device; debug builds aren't minified.

# Readable stack traces from user reports (map them with build/outputs/mapping/release/mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
