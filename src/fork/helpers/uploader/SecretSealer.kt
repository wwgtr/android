package desu.inugram.helpers.uploader

import java.lang.reflect.InvocationTargetException

// entiny: github wants secrets as libsodium sealed boxes; the in-app warp library carries go's nacl box, so the sealing is borrowed from it
object SecretSealer {
    fun available(): Boolean = try {
        Class.forName("inuwarp.Inuwarp").methods.any { it.name == "sealAnonymous" }
    } catch (_: Throwable) {
        false
    }

    fun seal(publicKey: String, value: String): String {
        val method = Class.forName("inuwarp.Inuwarp").methods.first { it.name == "sealAnonymous" && it.parameterTypes.size == 2 }
        return try {
            method.invoke(null, publicKey, value) as String
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }
}
