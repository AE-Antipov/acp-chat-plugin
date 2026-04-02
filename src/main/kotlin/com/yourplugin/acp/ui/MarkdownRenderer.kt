package com.yourplugin.acp.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.vladsch.flexmark.ext.autolink.AutolinkExtension
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListExtension
import com.vladsch.flexmark.ext.gfm.strikethrough.StrikethroughSubscriptExtension
import com.vladsch.flexmark.ext.tables.TablesExtension
import com.vladsch.flexmark.html.HtmlRenderer
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.data.MutableDataSet
import java.awt.Color
import java.net.URI
import java.nio.file.Path
import javax.swing.JEditorPane
import javax.swing.event.HyperlinkEvent

object MarkdownRenderer {
    private val options = MutableDataSet().apply {
        set(
            Parser.EXTENSIONS,
            listOf(
                TablesExtension.create(),
                AutolinkExtension.create(),
                StrikethroughSubscriptExtension.create(),
                TaskListExtension.create()
            )
        )
    }
    private val parser: Parser = Parser.builder(options).build()
    private val renderer: HtmlRenderer = HtmlRenderer.builder(options).build()

    fun createPane(project: Project, markdown: String, background: Color? = null): JEditorPane {
        return JEditorPane().apply {
            contentType = "text/html"
            isEditable = false
            isOpaque = false
            border = JBUI.Borders.empty()
            putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
            text = renderHtmlDocument(markdown, background)
            addHyperlinkListener { evt ->
                if (evt.eventType != HyperlinkEvent.EventType.ACTIVATED) return@addHyperlinkListener
                val target = evt.url?.toString() ?: evt.description ?: return@addHyperlinkListener
                if (!openProjectFile(project, target)) {
                    evt.url?.let(BrowserUtil::browse)
                }
            }
        }
    }

    fun renderHtmlDocument(markdown: String, background: Color? = null): String {
        val body = normalizeAnchors(renderer.render(parser.parse(markdown)))
        val bg = background?.let { colorHex(it.red, it.green, it.blue) } ?: "transparent"
        return """
            <html>
            <head>
              <style>
                body {
                  font-family: Segoe UI, sans-serif;
                  font-size: 12px;
                  margin: 0;
                  color: #d8dee9;
                  background: $bg;
                }
                p, ul, ol, pre, table, blockquote, h1, h2, h3, h4, h5, h6 {
                  margin-top: 0;
                  margin-bottom: 8px;
                }
                h1, h2, h3, h4, h5, h6 {
                  font-weight: 600;
                }
                code {
                  font-family: Consolas, Menlo, monospace;
                  background: #453317;
                  color: #ffd479;
                  font-weight: bold;
                }
                pre {
                  background: #252a33;
                  border: 1px solid #3c4450;
                  padding: 8px;
                }
                pre code {
                  background: transparent;
                  padding: 0;
                }
                blockquote {
                  margin-left: 0;
                  padding: 6px 10px;
                  border-left-width: 3px;
                  border-left-style: solid;
                  border-left-color: #4b5563;
                  background: #252a33;
                  color: #aeb8c5;
                }
                table {
                  border-collapse: collapse;
                  width: 100%;
                }
                th, td {
                  border: 1px solid #3c4450;
                  padding: 6px 8px;
                  text-align: left;
                }
                th {
                  background: #252a33;
                  font-weight: 600;
                }
                a {
                  color: #6cb6ff;
                  text-decoration: none;
                }
                hr {
                  border: none;
                  border-top: 1px solid #3c4450;
                  margin: 8px 0;
                }
              </style>
            </head>
            <body>$body</body>
            </html>
        """.trimIndent()
    }

    private fun normalizeAnchors(html: String): String {
        val hrefRegex = Regex("""href="([^"]+)"""")
        return hrefRegex.replace(html) { match ->
            val href = match.groupValues[1]
            if (href.contains("://") || href.startsWith("#")) {
                match.value
            } else {
                """href="acp-file:///$href""""
            }
        }
    }

    private fun openProjectFile(project: Project, target: String): Boolean {
        val normalized = target.removePrefix("file:///").removePrefix("acp-file:///")
        val uriPath = runCatching { URI(target) }.getOrNull()
        val rawPath = when {
            target.startsWith("acp-file:/") -> normalized.substringBefore('#')
            target.startsWith("file:/") -> uriPath?.path
            target.startsWith("idea://") -> uriPath?.query?.substringAfter("path=", "")
            else -> target.substringBefore('#')
        } ?: normalized.substringBefore('#')

        val path = runCatching {
            if (Path.of(rawPath).isAbsolute) {
                Path.of(rawPath)
            } else {
                Path.of(project.basePath ?: return false).resolve(rawPath)
            }
        }.getOrNull()?.normalize() ?: return false

        val projectBase = project.basePath?.let { runCatching { Path.of(it).normalize() }.getOrNull() }
        if (projectBase != null && !path.startsWith(projectBase)) {
            return false
        }

        val virtualFile = LocalFileSystem.getInstance().findFileByPath(path.toString()) ?: return false
        val line = extractLine(target)
        OpenFileDescriptor(project, virtualFile, maxOf(0, line - 1), 0).navigate(true)
        return true
    }

    private fun extractLine(target: String): Int {
        val fragment = target.substringAfter('#', "")
        return fragment.removePrefix("L").toIntOrNull() ?: 1
    }

    private fun colorHex(r: Int, g: Int, b: Int): String = "#%02x%02x%02x".format(r, g, b)
}
