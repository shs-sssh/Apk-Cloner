package com.guber.apkcloner.engine

import android.util.Log

class NativeLibPatcher(
	private val oldPkg: String,
	private val newPkg: String
) {
	private val oldPath = oldPkg.replace('.', '/')
	private val newPath = newPkg.replace('.', '/')

	private companion object {
		const val TAG = "NativeLibPatcher"
		const val MT_PROTECT_PACKAGE_TOKEN = "bin.mt.plus.cana"
		const val MT_PROTECT_PACKAGE_WIDTH = 16
		private val MT_PACKAGE_IDS = setOf("bin.mt.plus", "bin.mt.plus.canary")
	}

	fun shouldPatch(entryName: String): Boolean {
		return entryName.startsWith("lib/") && entryName.endsWith(".so")
	}

	fun patch(bytes: ByteArray, entryName: String): ByteArray? {
		val oldPkgBytes = oldPkg.toByteArray(Charsets.UTF_8)
		val oldPathBytes = oldPath.toByteArray(Charsets.UTF_8)
		val newPkgBytes = newPkg.toByteArray(Charsets.UTF_8)
		val newPathBytes = newPath.toByteArray(Charsets.UTF_8)

		val result = bytes.copyOf()
		var patched = false

		// MT 2.26.x libmtprotect stores this 16-byte package identifier as a
		// fixed-width binary field inside its JNI_OnLoad data table, not as a
		// null-terminated C string. The generic C-string validator correctly
		// rejects that binary record, so rewrite only this unique known token.
		if (entryName.endsWith("/libmtprotect.so") &&
			oldPkg in MT_PACKAGE_IDS &&
			newPkgBytes.isNotEmpty() &&
			newPkgBytes.size <= MT_PROTECT_PACKAGE_WIDTH) {
			if (replaceUniqueFixedWidthField(
				result,
				MT_PROTECT_PACKAGE_TOKEN.toByteArray(Charsets.UTF_8),
				newPkgBytes,
				MT_PROTECT_PACKAGE_WIDTH
			)) {
				patched = true
				Log.i(TAG, "Patched MT protection package field: $oldPkg -> $newPkg")
			}
		}

		val hasPkg = indexOf(bytes, oldPkgBytes) >= 0
		val hasPath = indexOf(bytes, oldPathBytes) >= 0

		if (hasPkg && replaceCStrings(result, oldPkgBytes, newPkgBytes)) {
			patched = true
		}
		if (hasPath && replaceCStrings(result, oldPathBytes, newPathBytes)) {
			patched = true
		}

		return if (patched) result else null
	}

	/**
	 * Replaces a unique fixed-width field without changing the surrounding binary
	 * layout. The new package is zero-padded to the original field width.
	 */
	private fun replaceUniqueFixedWidthField(
		data: ByteArray,
		oldValue: ByteArray,
		newValue: ByteArray,
		width: Int
	): Boolean {
		if (oldValue.size != width || newValue.isEmpty() || newValue.size > width) return false

		val pos = indexOf(data, oldValue)
		if (pos < 0 || indexOf(data, oldValue, pos + 1) >= 0) return false

		val replacement = ByteArray(width)
		System.arraycopy(newValue, 0, replacement, 0, newValue.size)
		System.arraycopy(replacement, 0, data, pos, width)
		return true
	}

	/**
	 * Replaces in-place all occurrences of [old] in [data] that are confirmed to be
	 * inside a valid null-terminated C string.
	 *
	 * Validation steps for each candidate match at position [pos]:
	 *   1. A null terminator must exist after the match (establishes available space).
	 *   2. Scanning backward finds the C string's start (nearest preceding null or
	 *      start of a bounded window).
	 *   3. Every byte from the string start to the null terminator must be printable
	 *      ASCII (0x20–0x7E). This rejects matches in structured binary data.
	 *   4. The new string must fit in the space up to and including the null.
	 */
	private fun replaceCStrings(data: ByteArray, old: ByteArray, new: ByteArray): Boolean {
		var pos = 0
		var replaced = false

		while (true) {
			pos = indexOf(data, old, pos)
			if (pos < 0) break

			val nullPos = findNullTerminator(data, pos + old.size)
			if (nullPos < 0) {
				pos += old.size
				continue
			}
			val nullTermIdx = nullPos - 1

			val prevNull = findPrevNull(data, pos - 1)
			val stringStart = if (prevNull < 0) 0 else prevNull + 1

			if (!isValidCStringRegion(data, stringStart, nullTermIdx)) {
				pos += old.size
				continue
			}

			val totalSpace = nullPos - pos
			if (new.size < totalSpace) {
				System.arraycopy(new, 0, data, pos, new.size)
				for (i in new.size until totalSpace) data[pos + i] = 0
				replaced = true
				pos += new.size
			} else {
				pos += old.size
			}
		}

		return replaced
	}

	private fun findNullTerminator(data: ByteArray, start: Int): Int {
		for (i in start until data.size) {
			if (data[i] == 0.toByte()) return i + 1
		}
		return -1
	}

	private fun findPrevNull(data: ByteArray, startBefore: Int): Int {
		val limit = maxOf(0, startBefore - 4096)
		var i = minOf(startBefore, data.size - 1)
		while (i >= limit) {
			if (data[i] == 0.toByte()) return i
			i--
		}
		return -1
	}

	private fun isValidCStringRegion(data: ByteArray, start: Int, nullPos: Int): Boolean {
		for (i in start until nullPos) {
			val b = data[i].toInt() and 0xFF
			if (b < 0x20 || b > 0x7E) return false
		}
		return true
	}

	private fun indexOf(haystack: ByteArray, needle: ByteArray, start: Int = 0): Int {
		if (needle.isEmpty() || needle.size > haystack.size || start < 0) return -1
		outer@ for (i in start..haystack.size - needle.size) {
			for (j in needle.indices) {
				if (haystack[i + j] != needle[j]) continue@outer
			}
			return i
		}
		return -1
	}
}
