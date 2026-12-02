package com.wenking.samoyedmusic.playback

import android.util.AtomicFile
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Android rename replaces files atomically; Windows File.renameTo does not. Test-only POSIX parity. */
@Implements(AtomicFile::class)
class WindowsAtomicFileShadow {
    companion object {
        @JvmStatic @Implementation
        fun rename(source: File, target: File) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}
