package com.nexora.momrecorder

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object MoMExporter {
    fun writeDocx(output: OutputStream, title: String, body: String) {
        ZipOutputStream(output).use { zip ->
            fun entry(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>""")
            entry("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>""")
            val paragraphs = (listOf(title) + body.split("\n")).joinToString("") { line ->
                val safe = line.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                "<w:p><w:r><w:t xml:space=\"preserve\">$safe</w:t></w:r></w:p>"
            }
            entry("word/document.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:body>$paragraphs<w:sectPr/></w:body></w:document>""")
        }
    }

    fun writePdf(output: OutputStream, title: String, body: String) {
        val pdf = PdfDocument()
        val paint = Paint().apply { textSize = 12f; isAntiAlias = true }
        val lines = mutableListOf<String>()
        (listOf(title, "") + body.split("\n")).forEach { raw ->
            if (raw.isEmpty()) lines.add("")
            else {
                var current = ""
                raw.split(" ").forEach { word ->
                    val candidate = if (current.isEmpty()) word else "$current $word"
                    if (paint.measureText(candidate) > 520f && current.isNotEmpty()) {
                        lines.add(current); current = word
                    } else current = candidate
                }
                lines.add(current)
            }
        }
        var pageNo = 1
        var index = 0
        while (index < lines.size) {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNo).create())
            var y = 48f
            while (index < lines.size && y < 800f) {
                page.canvas.drawText(lines[index], 40f, y, paint)
                y += 18f
                index++
            }
            pdf.finishPage(page)
            pageNo++
        }
        pdf.writeTo(output)
        pdf.close()
    }
}
