package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads material base colours from a GLB's JSON chunk (Filament can't read material parameters back). */
internal object GlbMaterials {
    private const val MAGIC = 0x46546C67 // "glTF"
    private const val JSON_CHUNK = 0x4E4F534A

    /** Material name → linear RGBA base colour factor (glTF default [1, 1, 1, 1]). Unnamed materials are skipped. */
    fun baseColors(glb: ByteBuffer): Map<String, FloatArray> {
        val b = glb.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        b.rewind()
        if (b.remaining() < 20 || b.getInt(0) != MAGIC || b.getInt(16) != JSON_CHUNK) return emptyMap()
        val len = b.getInt(12)
        val bytes = ByteArray(len)
        b.position(20)
        b.get(bytes)
        val materials = JSONObject(bytes.decodeToString()).optJSONArray("materials") ?: return emptyMap()
        val out = LinkedHashMap<String, FloatArray>()
        for (i in 0 until materials.length()) {
            val m = materials.optJSONObject(i) ?: continue
            val name = m.optString("name").ifBlank { continue }
            val f = m.optJSONObject("pbrMetallicRoughness")?.optJSONArray("baseColorFactor")
            out[name] = if (f != null && f.length() == 4) FloatArray(4) { f.getDouble(it).toFloat() } else floatArrayOf(1f, 1f, 1f, 1f)
        }
        return out
    }
}
