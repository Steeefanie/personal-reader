# Fail the build if the PDF dependency starts using any omitted lookup table.
-checkdiscard class org.bouncycastle.pqc.crypto.picnic.LowmcConstants { *; }
-checkdiscard class org.bouncycastle.pqc.crypto.sike.** { *; }
