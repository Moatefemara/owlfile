package com.owlfile.app

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.view.WindowManager
import android.widget.LinearLayout
import com.owlfile.core.*
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The vault's door: a password, and a finger when the phone has a reader. */
object Safebox {
    private val dir get() = Places.main + "/" + VaultFs.NAME
    private const val KEY = "owlfile-finger"
    private val finger get() = App.prefs.getString("finger", null)
    fun able(a: Host) = Build.VERSION.SDK_INT >= 28 && a.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT) && (Build.VERSION.SDK_INT < 29 || a.getSystemService(BiometricManager::class.java).let { if (Build.VERSION.SDK_INT >= 30) it.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) else @Suppress("DEPRECATION") it.canAuthenticate() } == BiometricManager.BIOMETRIC_SUCCESS)

    fun open(a: Host) = enter(a) { (a as? MainActivity)?.go(Loc(it, "/")) }
    fun enter(a: Host, then: (VaultFs) -> Unit) { Places.vault?.let { return then(it) }; later({ VaultFs.exists(Places.phone, dir) }, { a.snack(Words.fail(it)) }) { if (it) unlock(a, then) else create(a, then) } }
    private fun opened(a: Host, v: VaultFs, then: (VaultFs) -> Unit) { Places.vault = v; secure(a); if (v.unreadable > 0) a.snack(t("${files(v.unreadable.toLong())} في الخزنة مش مقروءين. سبتهم مكانهم ما لمستهمش.", "${files(v.unreadable.toLong())} in the vault can't be read. They were left alone.")); then(v) }
    /** Nothing of an open vault shows in screenshots or in the list of open apps. */
    /** Nothing of the vault goes into a screenshot or the list of recent apps. Every other page can be pictured as usual. */
    fun secure(a: Host) { if (Places.vault != null && a.stack.any { it.secret }) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    fun lock(a: MainActivity?) { val v = Places.vault ?: return; if (Jobs.active.isNotEmpty()) return; Places.vault = null; Shelf.items.values.filter { it.fs === v }.forEach { Shelf.drop(it.key) }; a?.back(v); v.close(); Near.forget(); a?.let { secure(it) } }

    private fun create(a: Host, then: (VaultFs) -> Unit) {
        val s = Sheet(a, t("اعمل خزنة", "Make a vault"), t("اللي جواها بيتقفل بكلمة سر، ومش بيظهر في الاستوديو ولا في أي برنامج تاني.", "What goes in is locked with a password, and shows in no gallery or other app.")); val p = Field(a, t("كلمة السر", "Password"), secret = true); val q = Field(a, t("اكتبها تاني", "Type it again"), secret = true); var fin = able(a)
        s.put(p).put(q).put(a.note(t("مفيش أي طريقة ترجّع الملفات لو نسيت كلمة السر، لا عندي ولا عند حد. اكتبها في مكان آمن.", "If the password is forgotten there is no way back to the files, for anyone. Write it down somewhere safe."), R.drawable.ic_warn)); if (fin) s.put(a.item(R.drawable.ic_finger, t("افتحها بالبصمة كمان", "Open with a fingerprint too"), end = Toggle(a, true, t("البصمة", "Fingerprint")) { fin = it }))
        fun go() { if (p.value.length < 4) { p.error(t("4 حروف على الأقل.", "At least 4 characters.")); return }; if (p.value != q.value) { q.error(t("مش زي الأولى.", "Not the same as the first.")); return }; s.busy(true); val w = p.value; later({ VaultFs.create(Places.phone, dir, w) }, { s.busy(false); p.error(Words.fail(it)) }) { v -> s.busy(false); s.dismiss(); if (fin) keep(a, v) { opened(a, v, then) } else opened(a, v, then) } }
        q.onDone = ::go; s.put(a.button(t("اعمل الخزنة", "Make the vault"), res = R.drawable.ic_lock) { go() }).show(); p.focus()
    }
    private fun unlock(a: Host, then: (VaultFs) -> Unit) {
        val s = Sheet(a, t("افتح الخزنة", "Open the vault")); val p = Field(a, t("كلمة السر", "Password"), secret = true); s.put(p)
        fun go() { if (p.value.isEmpty()) return; s.busy(true); val w = p.value; later({ VaultFs.open(Places.phone, dir, w) }, { s.busy(false); p.error(if (it.why == Why.PASSWORD) t("كلمة السر غلط.", "Wrong password.") else Words.fail(it)) }) { s.busy(false); s.dismiss(); opened(a, it, then) } }
        p.onDone = ::go; val f = finger; val b = a.button(t("افتح", "Open"), res = R.drawable.ic_unlock) { go() }
        val touch = { later({ ready(f!!) }, { App.prefs.edit().remove("finger").apply(); p.error(t("بصمات الموبايل اتغيرت. اكتب كلمة السر المرة دي.", "The phone's fingerprints changed. Type the password this time.")) }) { c -> ask(a, c, t("افتح الخزنة", "Open the vault")) { d -> later({ VaultFs.openWith(Places.phone, dir, d.doFinal(android.util.Base64.decode(f!!.substringAfter(':'), 2))) }, { p.error(Words.fail(it)) }) { s.dismiss(); opened(a, it, then) } } }; Unit }
        if (f != null && able(a)) { s.put(a.row(b.grow(), a.button(t("بالبصمة", "Fingerprint"), false, R.drawable.ic_finger) { touch() }.grow(), gap = 10)).show(); touch() } else { s.put(b).show(); p.focus() }
    }
    private fun key(make: Boolean): SecretKey { val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; if (!make) return ks.getKey(KEY, null) as SecretKey; return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(KeyGenParameterSpec.Builder(KEY, 3).setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true).build()) }.generateKey() }
    private fun ready(f: String): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(2, key(false), GCMParameterSpec(128, android.util.Base64.decode(f.substringBefore(':'), 2))) }
    /** Locks the vault's own key with a key that only a finger can use. */
    fun keep(a: Host, v: VaultFs, done: () -> Unit) { later({ Cipher.getInstance("AES/GCM/NoPadding").apply { init(1, key(true)) } }, { done() }) { c -> ask(a, c, t("بصمتك للخزنة", "Your finger for the vault"), { done() }) { d -> val k = v.secret(); val b = d.doFinal(k); k.fill(0); App.prefs.edit().putString("finger", android.util.Base64.encodeToString(d.iv, 2) + ":" + android.util.Base64.encodeToString(b, 2)).apply(); done() } } }
    fun forgetFinger() = App.prefs.edit().remove("finger").apply()
    val fingerOn get() = finger != null
    @android.annotation.TargetApi(28) private fun ask(a: Host, c: Cipher, title: String, no: () -> Unit = {}, yes: (Cipher) -> Unit) { BiometricPrompt.Builder(a).setTitle(title).setNegativeButton(t("كلمة السر", "Password"), a.mainExecutor) { _, _ -> no() }.build().authenticate(BiometricPrompt.CryptoObject(c), CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() { override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = yes(r.cryptoObject!!.cipher!!); override fun onAuthenticationError(e: Int, s: CharSequence?) { if (e != 13) no() } }) }

    fun into(a: Host, l: List<Node>) = enter(a) { v -> Jobs.start(Run(Transfer(l.map { it.loc }, Loc(v, "/"), true, null, { null }), R.drawable.ic_lock, t("بنقل ${things(l.size.toLong())} للخزنة", "Moving ${things(l.size.toLong())} to the vault")) { j -> t("${things(j.made.size.toLong())} في الخزنة", "${things(j.made.size.toLong())} in the vault") }) }
    fun change(a: Host) { val s = Sheet(a, t("غيّر كلمة سر الخزنة", "Change the vault's password")); val o = Field(a, t("القديمة", "Old one"), secret = true); val n = Field(a, t("الجديدة", "New one"), secret = true); val q = Field(a, t("الجديدة تاني", "New one again"), secret = true); s.put(o).put(n).put(q).put(a.button(t("غيّرها", "Change it")) { if (n.value.length < 4) { n.error(t("4 حروف على الأقل.", "At least 4 characters.")); return@button }; if (n.value != q.value) { q.error(t("مش زي الأولى.", "Not the same as the first.")); return@button }; s.busy(true); val (x, y) = o.value to n.value; later({ VaultFs.change(Places.phone, dir, x, y) }, { s.busy(false); o.error(if (it.why == Why.PASSWORD) t("كلمة السر القديمة غلط.", "The old password is wrong.") else Words.fail(it)) }) { s.busy(false); s.dismiss(); a.snack(t("اتغيّرت.", "Changed.")) } }).show(); o.focus() }
    fun exists() = java.io.File(dir).isDirectory
}
