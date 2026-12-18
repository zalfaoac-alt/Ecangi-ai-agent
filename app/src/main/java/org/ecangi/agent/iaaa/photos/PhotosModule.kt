package org.ecangi.agent.iaaa.photos

import android.Manifest
import android.content.Context
import android.os.Build
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/** His photos: find, albums, duplicates, move/copy, edit copies, trash/restore (Android confirms), describe, share. */
class PhotosModule(context: Context) : AgentModule {
    companion object {
        const val ID = "photos"
        /** Pure: the permission Android needs to read photos on this version. */
        fun permissionFor(sdk: Int) = if (sdk >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        fun permissionsFor(sdk: Int): List<String> = if (sdk >= 34)
            listOf(permissionFor(sdk), "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        else listOf(permissionFor(sdk))
        fun hasPhotoPermission(permissions: List<String>, granted: (String) -> Boolean): Boolean =
            permissions.isNotEmpty() && permissions.any(granted)
    }
    override val id = ID
    override val name = "الصور / Photos"
    override val description = "Finds, organises, de-duplicates and edits your photos. Changes ask you first; nothing is deleted for good."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = permissionsFor(Build.VERSION.SDK_INT)
    override val tools: List<NativeTool> = PhotoTools(context.applicationContext).all
    override val toolPermissions = tools.associate { it.definition.name to if (it.definition.name == "photos_describe") ToolPermission.NATIVE_PAYLOAD_APPROVAL else ToolPermission.READ_ONLY }
    override fun start() = Unit
    override fun stop() = Unit
}
