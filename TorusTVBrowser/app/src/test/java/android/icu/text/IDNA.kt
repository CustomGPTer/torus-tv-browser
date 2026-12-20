// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package android.icu.text

/** Uses ICU on the JVM to exercise the same UTS #46 rules as Android's ICU adapter. */
class IDNA private constructor(options: Int) {
    private val engine = com.ibm.icu.text.IDNA.getUTS46Instance(options)

    fun nameToASCII(source: CharSequence, result: StringBuilder, info: Info): StringBuilder =
        engine.nameToASCII(source, result, info.delegate)

    class Info {
        internal val delegate = com.ibm.icu.text.IDNA.Info()
        fun hasErrors(): Boolean = delegate.hasErrors()
    }

    companion object {
        @JvmStatic fun getUTS46Instance(options: Int) = IDNA(options)
    }
}
