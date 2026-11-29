/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger

import com.exteragram.messenger.plugins.PluginsController
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import org.telegram.ui.ActionBar.BaseFragment
import java.io.File
import java.util.Locale

object ExteraFileHandler {

    @JvmStatic
    fun open(fragment: BaseFragment?, messageObject: MessageObject?): Boolean {
        if (fragment == null || messageObject == null) return false
        val attachPath = messageObject.messageOwner?.attachPath
        var file: File? = if (!attachPath.isNullOrEmpty()) File(attachPath) else null
        if (file == null || !file.exists()) {
            val path = FileLoader.getInstance(messageObject.currentAccount).getPathToMessage(messageObject.messageOwner)
            if (path != null && path.exists()) {
                file = path
            }
        }
        if (file == null || !file.exists()) {
            return false
        }
        return open(fragment, file, messageObject.documentName, messageObject)
    }

    @JvmStatic
    fun open(fragment: BaseFragment?, file: File?, fileName: String?, source: MessageObject?): Boolean {
        if (fragment == null || file == null || !file.exists()) return false
        val name = fileName?.lowercase(Locale.ROOT) ?: file.name.lowercase(Locale.ROOT)
        if (PluginsController.isPlugin(file, source) || name.endsWith(".plugin")) {
            val path = file.absolutePath
            if (source != null) {
                PluginsController.getInstance().showInstallDialog(fragment, source, path)
            } else {
                PluginsController.getInstance().showInstallDialog(fragment, path)
            }
            return true
        }
        return false
    }
}
