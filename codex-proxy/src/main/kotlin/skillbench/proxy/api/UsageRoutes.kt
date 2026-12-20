package skillbench.proxy.api

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import skillbench.proxy.application.UsageDashboard
import java.io.IOException

internal fun Route.usageRoutes(dashboard: UsageDashboard) {
    fun asset(path: String, name: String, type: ContentType) {
        val content by lazy {
            requireNotNull(dashboard.javaClass.getResource("/usage/$name")).readText()
        }
        get(path) {
            call.response.header("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'")
            call.respondText(content, type)
        }
    }

    asset("/usage", "index.html", ContentType.Text.Html)
    asset("/usage/demo", "index.html", ContentType.Text.Html)
    asset("/usage/style.css", "style.css", ContentType.Text.CSS)
    asset("/usage/app.js", "app.js", ContentType.Application.JavaScript)
    asset("/usage/demo.json", "demo.json", ContentType.Application.Json)
    get("/usage/data") {
        call.response.header("Cache-Control", "no-store")
        val summary = try {
            dashboard.summary()
        } catch (_: IOException) {
            call.respond(HttpStatusCode.ServiceUnavailable)
            return@get
        }
        call.respond(summary)
    }
}
