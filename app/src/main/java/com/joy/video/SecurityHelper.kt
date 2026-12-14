package com.joy.video

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

object SecurityHelper {

    fun isBiometricAvailable(ctx: Context): Boolean {
        return try {
            val bm = ctx.getSystemService(BiometricManager::class.java)
            bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) {
            false
        }
    }

    fun showPinDialog(
        activity: Activity,
        palette: AppPalette,
        titleText: String,
        subtitleText: String,
        isSetup: Boolean,
        allowCancel: Boolean,
        allowBiometric: Boolean = !isSetup && VideoStore.isBiometricEnabled(activity),
        onSuccess: (String) -> Unit,
        onCancel: (() -> Unit)? = null
    ) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(allowCancel)
        dialog.setOnCancelListener { onCancel?.invoke() }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(d(22), d(24), d(22), d(20))
            background = ThemeHelper.roundRect(palette.surface, d(22).toFloat(), palette.border, d(1))
        }

        val iconView = TextView(activity).apply {
            text = "🔒"
            textSize = 28f
            gravity = Gravity.CENTER
        }
        root.addView(iconView)

        val titleView = TextView(activity).apply {
            text = titleText
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            setPadding(0, d(8), 0, d(4))
        }
        root.addView(titleView)

        val subView = TextView(activity).apply {
            text = subtitleText
            textSize = 13f
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, d(16))
        }
        root.addView(subView)

        val dotsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, d(18))
        }
        val dotViews = Array(4) {
            TextView(activity).apply {
                text = "○"
                textSize = 24f
                setTextColor(palette.accent)
                setPadding(d(10), 0, d(10), 0)
            }
        }
        dotViews.forEach { dotsRow.addView(it) }
        root.addView(dotsRow)

        val entered = StringBuilder()
        var firstPin = ""

        fun refreshDots() {
            for (i in 0 until 4) {
                dotViews[i].text = if (i < entered.length) "●" else "○"
            }
        }

        fun onDigit(digit: String) {
            if (entered.length >= 4) return
            entered.append(digit)
            refreshDots()
            if (entered.length == 4) {
                val code = entered.toString()
                if (isSetup) {
                    if (firstPin.isEmpty()) {
                        firstPin = code
                        entered.clear()
                        refreshDots()
                        subView.text = "Confirm your 4-digit PIN"
                        subView.setTextColor(palette.accent)
                    } else {
                        if (code == firstPin) {
                            dialog.dismiss()
                            onSuccess(code)
                        } else {
                            firstPin = ""
                            entered.clear()
                            refreshDots()
                            subView.text = "PINs did not match. Try again"
                            subView.setTextColor(palette.danger)
                        }
                    }
                } else {
                    if (VideoStore.verifyPin(activity, code)) {
                        dialog.dismiss()
                        onSuccess(code)
                    } else {
                        entered.clear()
                        refreshDots()
                        subView.text = "Wrong PIN. Try again"
                        subView.setTextColor(palette.danger)
                    }
                }
            }
        }

        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (allowBiometric && isBiometricAvailable(activity)) "👆" else "", "0", "⌫")
        )

        for (r in rows) {
            val rowLayout = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, d(4), 0, d(4))
            }
            for (label in r) {
                val btn = Button(activity).apply {
                    text = label
                    textSize = 18f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(palette.textPrimary)
                    isAllCaps = false
                    background = if (label.isEmpty()) null else ThemeHelper.roundRect(palette.surfaceElevated, d(16).toFloat())
                    val lp = LinearLayout.LayoutParams(d(68), d(52))
                    lp.setMargins(d(6), d(2), d(6), d(2))
                    layoutParams = lp
                    isEnabled = label.isNotEmpty()
                    setOnClickListener {
                        when (label) {
                            "⌫" -> {
                                if (entered.isNotEmpty()) {
                                    entered.deleteCharAt(entered.length - 1)
                                    refreshDots()
                                }
                            }
                            "👆" -> launchBiometric(activity, titleText) {
                                dialog.dismiss()
                                onSuccess("")
                            }
                            else -> onDigit(label)
                        }
                    }
                }
                rowLayout.addView(btn)
            }
            root.addView(rowLayout)
        }

        if (allowCancel) {
            val cancelBtn = TextView(activity).apply {
                text = "Cancel"
                textSize = 14f
                setTextColor(palette.textSecondary)
                gravity = Gravity.CENTER
                setPadding(d(16), d(14), d(16), d(4))
                setOnClickListener {
                    dialog.dismiss()
                    onCancel?.invoke()
                }
            }
            root.addView(cancelBtn)
        }

        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(d(310), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()

        if (allowBiometric && isBiometricAvailable(activity)) {
            launchBiometric(activity, titleText) {
                if (dialog.isShowing) {
                    dialog.dismiss()
                    onSuccess("")
                }
            }
        }
    }

    fun launchBiometric(activity: Activity, title: String, onVerified: () -> Unit) {
        if (!isBiometricAvailable(activity)) return
        try {
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle("Verify with fingerprint")
                .setNegativeButton("Use PIN", activity.mainExecutor) { _, _ -> }
                .build()
            prompt.authenticate(
                CancellationSignal(),
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onVerified()
                    }
                }
            )
        } catch (_: Exception) {
        }
    }

    fun showSecuritySettingsDialog(activity: Activity, palette: AppPalette, onChanged: () -> Unit) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val hasLock = VideoStore.isLockEnabled(activity)
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(22), d(22), d(22), d(18))
            background = ThemeHelper.roundRect(palette.surface, d(22).toFloat(), palette.border, d(1))
        }

        val title = TextView(activity).apply {
            text = if (hasLock) "🔒 Security Active" else "🔓 App Security"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        }
        root.addView(title)

        val desc = TextView(activity).apply {
            text = if (hasLock) {
                "PIN protection is enabled for opening Video and viewing hidden folders."
            } else {
                "Protect Video and hidden folders with a 4-digit PIN or fingerprint."
            }
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, d(6), 0, d(16))
        }
        root.addView(desc)

        fun makeActionBtn(label: String, bgColor: Int, txtColor: Int, onClick: () -> Unit): Button {
            return Button(activity).apply {
                text = label
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                isAllCaps = false
                setTextColor(txtColor)
                background = ThemeHelper.roundRect(bgColor, d(14).toFloat())
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    d(46)
                )
                lp.setMargins(0, d(6), 0, d(6))
                layoutParams = lp
                setOnClickListener { onClick() }
            }
        }

        if (!hasLock) {
            root.addView(
                makeActionBtn("Set 4-Digit PIN", palette.chipActiveBg, Color.WHITE) {
                    dialog.dismiss()
                    showPinDialog(
                        activity = activity,
                        palette = palette,
                        titleText = "Create PIN",
                        subtitleText = "Enter a new 4-digit PIN",
                        isSetup = true,
                        allowCancel = true,
                        onSuccess = { pin ->
                            VideoStore.setPin(activity, pin)
                            if (isBiometricAvailable(activity)) {
                                VideoStore.setBiometricEnabled(activity, true)
                            }
                            Toast.makeText(activity, "Security PIN enabled", Toast.LENGTH_SHORT).show()
                            onChanged()
                        }
                    )
                }
            )
        } else {
            if (isBiometricAvailable(activity)) {
                val bioRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(d(14), d(10), d(14), d(10))
                    background = ThemeHelper.roundRect(palette.surfaceElevated, d(14).toFloat())
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, d(4), 0, d(10))
                    layoutParams = lp
                }
                val bioLabel = TextView(activity).apply {
                    text = "Fingerprint Unlock"
                    textSize = 14f
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val bioSwitch = Switch(activity).apply {
                    isChecked = VideoStore.isBiometricEnabled(activity)
                    setOnCheckedChangeListener { _, isChecked ->
                        VideoStore.setBiometricEnabled(activity, isChecked)
                    }
                }
                bioRow.addView(bioLabel)
                bioRow.addView(bioSwitch)
                root.addView(bioRow)
            }

            root.addView(
                makeActionBtn("Change PIN", palette.surfaceElevated, palette.textPrimary) {
                    dialog.dismiss()
                    showPinDialog(
                        activity = activity,
                        palette = palette,
                        titleText = "Verify Current PIN",
                        subtitleText = "Enter current PIN to change",
                        isSetup = false,
                        allowCancel = true,
                        onSuccess = {
                            showPinDialog(
                                activity = activity,
                                palette = palette,
                                titleText = "New PIN",
                                subtitleText = "Enter new 4-digit PIN",
                                isSetup = true,
                                allowCancel = true,
                                onSuccess = { newPin ->
                                    VideoStore.setPin(activity, newPin)
                                    Toast.makeText(activity, "PIN updated", Toast.LENGTH_SHORT).show()
                                    onChanged()
                                }
                            )
                        }
                    )
                }
            )

            root.addView(
                makeActionBtn("Remove / Delete Security", palette.danger, Color.WHITE) {
                    dialog.dismiss()
                    showPinDialog(
                        activity = activity,
                        palette = palette,
                        titleText = "Remove Security",
                        subtitleText = "Verify PIN to delete security lock",
                        isSetup = false,
                        allowCancel = true,
                        onSuccess = {
                            AlertDialog.Builder(activity)
                                .setTitle("Delete Security Lock?")
                                .setMessage("This will remove your PIN and fingerprint lock completely.")
                                .setPositiveButton("Delete") { _, _ ->
                                    VideoStore.clearSecurity(activity)
                                    Toast.makeText(activity, "Security removed", Toast.LENGTH_SHORT).show()
                                    onChanged()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    )
                }
            )
        }

        val closeBtn = TextView(activity).apply {
            text = "Close"
            textSize = 14f
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, d(12), 0, d(2))
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(closeBtn)

        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(d(320), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }
}
