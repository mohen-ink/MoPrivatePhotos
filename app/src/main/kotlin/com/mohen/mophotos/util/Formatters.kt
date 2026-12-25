package com.mohen.mophotos.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NaturalSort {
    val comparator: Comparator<String> = Comparator { a, b -> compareNatural(a, b) }

    fun compareNatural(s1: String, s2: String): Int {
        var i1 = 0
        var i2 = 0
        val n1 = s1.length
        val n2 = s2.length

        while (i1 < n1 && i2 < n2) {
            val c1 = s1[i1]
            val c2 = s2[i2]

            if (c1.isDigit() && c2.isDigit()) {
                var z1 = i1
                while (z1 < n1 && s1[z1] == '0') z1++
                var e1 = z1
                while (e1 < n1 && s1[e1].isDigit()) e1++

                var z2 = i2
                while (z2 < n2 && s2[z2] == '0') z2++
                var e2 = z2
                while (e2 < n2 && s2[e2].isDigit()) e2++

                val len1 = e1 - z1
                val len2 = e2 - z2
                if (len1 != len2) return len1.compareTo(len2)

                for (k in 0 until len1) {
                    val d1 = s1[z1 + k]
                    val d2 = s2[z2 + k]
                    if (d1 != d2) return d1.compareTo(d2)
                }

                val rawLen1 = e1 - i1
                val rawLen2 = e2 - i2
                if (rawLen1 != rawLen2) return rawLen1.compareTo(rawLen2)

                i1 = e1
                i2 = e2
            } else {
                val u1 = c1.lowercaseChar()
                val u2 = c2.lowercaseChar()
                if (u1 != u2) return u1.compareTo(u2)
                i1++
                i2++
            }
        }
        return (n1 - i1).compareTo(n2 - i2)
    }
}

object Formatters {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) + 500L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatDateTime(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return sdf.format(Date(epochMs))
    }

    fun formatDateOnly(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy年M月d日", Locale.getDefault())
        return sdf.format(Date(epochMs))
    }
}
