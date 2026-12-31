package org.ecangi.agent.cleanv2

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient

/** Printing an answer through Android's own print service (any printer or "Save as PDF"). */
object PrintAnswer {
    /** Pure: the text as a simple printable page; every character is escaped, nothing in it can run. */
    fun page(title: String, text: String): String =
        "<html><head><meta charset=\"utf-8\"><style>body{font-family:sans-serif;font-size:14pt;line-height:1.5}" +
            "h1{font-size:16pt}pre{white-space:pre-wrap;font-family:inherit}</style></head>" +
            "<body dir=\"auto\"><h1>${escape(title)}</h1><pre>${escape(text)}</pre></body></html>"

    internal fun escape(value: String): String = buildString(value.length) {
        for (c in value) append(
            when (c) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&#39;"
                else -> c
            }
        )
    }

    /**
     * Nothing else holds the page while it loads; collected then, the dialog would never open and nobody would
     * say why.
     */
    private var waiting: WebView? = null

    /** Opens the print dialog. Needs an Activity context, called on the main thread. */
    fun print(context: Context, title: String, text: String) = printPage(context, title, page(title, text))

    internal fun printPage(context: Context, title: String, html: String) {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: throw java.io.IOException("no print service")
        val view = WebView(context)
        waiting = view
        view.settings.javaScriptEnabled = false
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(page: WebView, url: String?) {
                manager.print(title, page.createPrintDocumentAdapter(title), PrintAttributes.Builder().build())
                if (waiting === page) waiting = null   // the print dialog holds it from here
            }
        }
        view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }
}
