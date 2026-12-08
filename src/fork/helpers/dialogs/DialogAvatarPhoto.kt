package desu.inugram.helpers.dialogs

import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Cells.DialogCell
import org.telegram.ui.PhotoViewer

// entiny: a tap on a chat's picture in the chat list opens the picture full screen, growing out of the avatar; chats without a picture open as usual
object DialogAvatarPhoto {
    @JvmStatic
    fun open(fragment: BaseFragment, cell: DialogCell): Boolean {
        val dialogId = cell.dialogId
        if (dialogId == 0L || DialogObject.isEncryptedDialog(dialogId)) return false
        val controller = fragment.messagesController
        val big: TLRPC.FileLocation
        val location: ImageLocation?
        if (dialogId > 0) {
            val user = controller.getUser(dialogId) ?: return false
            val photo = user.photo ?: return false
            big = photo.photo_big ?: return false
            if (photo.dc_id != 0) big.dc_id = photo.dc_id
            location = ImageLocation.getForUserOrChat(user, ImageLocation.TYPE_BIG)
        } else {
            val chat = controller.getChat(-dialogId) ?: return false
            val photo = chat.photo ?: return false
            big = photo.photo_big ?: return false
            if (photo.dc_id != 0) big.dc_id = photo.dc_id
            location = ImageLocation.getForUserOrChat(chat, ImageLocation.TYPE_BIG)
        }
        return try {
            val provider = object : PhotoViewer.EmptyPhotoViewerProvider() {
                override fun getPlaceForPhoto(messageObject: MessageObject?, fileLocation: TLRPC.FileLocation?, index: Int, needPreview: Boolean, closing: Boolean): PhotoViewer.PlaceProviderObject? {
                    if (fileLocation == null || !cell.isAttachedToWindow || cell.dialogId != dialogId) return null
                    val coords = IntArray(2)
                    cell.getLocationInWindow(coords)
                    return PhotoViewer.PlaceProviderObject().apply {
                        viewX = coords[0]
                        viewY = coords[1]
                        parentView = cell
                        imageReceiver = cell.avatarImage
                        this.dialogId = dialogId
                        thumb = cell.avatarImage.bitmapSafe
                        size = -1
                        radius = cell.avatarImage.getRoundRadius(true)
                        scale = cell.scaleX
                    }
                }

                override fun willHidePhotoViewer() {
                    cell.avatarImage.setVisible(true, true)
                }
            }
            PhotoViewer.getInstance().setParentActivity(fragment)
            PhotoViewer.getInstance().openPhoto(big, location, provider)
        } catch (e: Throwable) {
            FileLog.e(e)
            false
        }
    }
}
