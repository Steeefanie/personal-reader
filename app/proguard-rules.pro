-keep class com.shockwave.pdfium.** { *; }
# PDFBox supplies consumer rules for its reflective security handlers and document classes.
# Keeping the whole library would also retain its unused PDF writing and signing paths.
-keep,allowobfuscation class com.tom_roush.pdfbox.pdmodel.common.PDPageLabelRange {
    public <init>(com.tom_roush.pdfbox.cos.COSDictionary);
}
# PDFBox is used only for text extraction; optional JPEG2000 image codecs are not bundled.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder
