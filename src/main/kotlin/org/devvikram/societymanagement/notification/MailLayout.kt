package org.devvikram.societymanagement.notification

// A button in a mail: its label and the link it opens.
data class MailAction(val label: String, val url: String)

// The one look every mail shares: "Hello <name>", paragraphs, buttons, the sender's name. Builds the plain
// text and the HTML from the same content, so they never say different things.
object MailLayout {
    fun message(to: String, subject: String, name: String, lines: List<String>, actions: List<MailAction>, signature: String) =
        MailMessage(to, subject, text(name, lines, actions, signature), html(name, lines, actions, signature))

    private fun text(name: String, lines: List<String>, actions: List<MailAction>, signature: String) = buildString {
        appendLine("Hello $name,")
        appendLine()
        lines.forEach { appendLine(it); appendLine() }
        actions.forEach { appendLine("${it.label}: ${it.url}"); appendLine() }
        append("— $signature")
    }

    private fun html(name: String, lines: List<String>, actions: List<MailAction>, signature: String) = buildString {
        append("<div style=\"font-family:Arial,sans-serif;font-size:14px;color:#1f2937;line-height:1.5\">")
        append("<p>Hello ${esc(name)},</p>")
        lines.forEach { append("<p>${esc(it)}</p>") }
        actions.forEachIndexed { i, it ->
            // The first button is the main one; any others are outlined.
            val style = if (i == 0) "background:#2563eb;color:#fff;border:1px solid #2563eb"
            else "background:#fff;color:#2563eb;border:1px solid #2563eb"
            append("<p><a href=\"${esc(it.url)}\" style=\"display:inline-block;padding:10px 16px;$style;")
            append("text-decoration:none;border-radius:6px\">${esc(it.label)}</a></p>")
        }
        append("<p style=\"color:#6b7280\">— ${esc(signature)}</p></div>")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
