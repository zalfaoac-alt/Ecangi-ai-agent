package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Row
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.composio.AppDirectory
import org.ecangi.agent.iaaa.composio.ComposioAccounts

/** What the directory says instead of a list, and about one app. */
internal object AppDirectoryWords {
    fun cut(found: AppDirectory.Found): String = if (found.total <= found.apps.size) "" else
        tr("يظهر %s من %s. اطلب المزيد، أو اكتب اسماً لتضييق القائمة.", found.apps.size, found.total)

    fun none(strict: Boolean, key: Boolean): String = when {
        strict -> tr("الوضع المحلي الصارم مشغّل، فلا يسأل Eagle أي خدمة خارجية.")
        !key -> tr("أضف مفتاح Composio من «مفاتيح الخدمات» أولاً، ثم اختر التطبيقات هنا.")
        else -> tr("لا تطبيق بهذا الاسم. جرّب اسمه بالإنكليزية.")
    }

    /** The state of his link to this app, or what connecting it asks of him. */
    fun state(app: AppDirectory.App, live: List<ComposioAccounts.Row>?): String {
        val mine = live.orEmpty().filter { it.toolkit == app.slug }
        return when {
            app.noSignIn -> tr("يعمل بلا تسجيل دخول.")
            mine.any { it.state == "connected" } -> tr("موصول.")
            mine.isNotEmpty() -> mine.firstNotNullOfOrNull { AccountLinkWords.state(it.state) } ?:
                tr("حالة الربط غير معروفة الآن.")
            app.ready -> tr("غير موصول. يُوصل بضغطة ثم تسجيل دخولك في صفحة التطبيق.")
            else -> tr("يطلب هذا التطبيق مفتاحاً خاصاً بك من موقعه قبل وصله.")
        }
    }

    fun connected(app: AppDirectory.App, live: List<ComposioAccounts.Row>?): Boolean =
        app.noSignIn || live.orEmpty().any { it.toolkit == app.slug && it.state == "connected" }
}
