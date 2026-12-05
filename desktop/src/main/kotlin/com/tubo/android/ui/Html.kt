package com.tubo.android.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import com.tubo.android.platform.HtmlText

/** HTML simples do YouTube (<br>, <a>, <b>, <i>) para texto com links. Outras marcas são ignoradas. */
fun annotatedFromHtml(
    html: String,
    linkStyles: TextLinkStyles? = null,
    linkInteractionListener: LinkInteractionListener? = null,
): AnnotatedString = buildAnnotatedString {
    val tag = Regex("<(/?)([a-zA-Z]+)([^>]*)>")
    var pos = 0
    var linkUrl: String? = null
    var bold = 0
    var italic = 0

    fun emit(text: String) {
        if (text.isEmpty()) return
        val t = HtmlText.unescape(text)
        val style = SpanStyle(
            fontWeight = if (bold > 0) FontWeight.Bold else null,
            fontStyle = if (italic > 0) FontStyle.Italic else null,
        )
        val url = linkUrl
        if (url != null) {
            withLink(LinkAnnotation.Url(url, linkStyles, linkInteractionListener)) { withStyle(style) { append(t) } }
        } else withStyle(style) { append(t) }
    }

    for (m in tag.findAll(html)) {
        emit(html.substring(pos, m.range.first))
        pos = m.range.last + 1
        val closing = m.groupValues[1] == "/"
        when (m.groupValues[2].lowercase()) {
            "br" -> append("\n")
            "p", "div" -> if (closing) append("\n")
            "a" -> linkUrl = if (closing) null else Regex("href\\s*=\\s*[\"']([^\"']*)[\"']").find(m.groupValues[3])?.groupValues?.get(1)?.let(HtmlText::unescape)
            "b", "strong" -> if (closing) bold-- else bold++
            "i", "em" -> if (closing) italic-- else italic++
        }
    }
    emit(html.substring(pos))
}
