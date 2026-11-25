package com.jiannuoc.antigravityremote

import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class LoginController(
    private val activity: AppCompatActivity,
    private val scope: CoroutineScope,
    private val onLoginSucceeded: (TunnelState) -> Unit
) {
    private val loginScreen: View = activity.findViewById(R.id.loginScreen)
    private val usernameInput: EditText = activity.findViewById(R.id.loginUsernameInput)
    private val passwordInput: EditText = activity.findViewById(R.id.loginPasswordInput)
    private val togglePwdBtn: TextView = activity.findViewById(R.id.togglePwdVisibilityBtn)
    private val advancedServerPanel: View = activity.findViewById(R.id.advancedServerPanel)
    private val serverInput: EditText = activity.findViewById(R.id.loginServerInput)
    private val errorText: TextView = activity.findViewById(R.id.loginErrorText)
    private val progressCard: View = activity.findViewById(R.id.loginProgressCard)
    private val stepDots: List<View> = listOf(
        activity.findViewById(R.id.loginStep1Dot),
        activity.findViewById(R.id.loginStep2Dot),
        activity.findViewById(R.id.loginStep3Dot)
    )
    private val progressText: TextView = activity.findViewById(R.id.loginProgressText)
    private val submitBtn: TextView = activity.findViewById(R.id.loginSubmitBtn)

    private var passwordVisible = false

    init {
        usernameInput.setText(SecureConfigStore.loadLastUsername(activity))
        val lastServer = SecureConfigStore.loadLastServerAddr(activity)
        serverInput.setText(lastServer)
        if (lastServer.isBlank()) {
            advancedServerPanel.visibility = View.VISIBLE
        }

        togglePwdBtn.setOnClickListener {
            passwordVisible = !passwordVisible
            passwordInput.inputType = if (passwordVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            passwordInput.setSelection(passwordInput.text?.length ?: 0)
            togglePwdBtn.text = if (passwordVisible) "隐藏" else "显示"
        }

        activity.findViewById<View>(R.id.toggleAdvancedServerBtn).setOnClickListener {
            advancedServerPanel.visibility =
                if (advancedServerPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        submitBtn.setOnClickListener { submitLogin() }
    }

    fun show(errorMessage: String?) {
        loginScreen.visibility = View.VISIBLE
        if (!errorMessage.isNullOrBlank()) {
            errorText.text = errorMessage
            errorText.visibility = View.VISIBLE
        } else {
            errorText.visibility = View.GONE
        }
    }

    fun hide() {
        loginScreen.visibility = View.GONE
    }

    fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        loginScreen.setPadding(left, top, right, bottom)
    }

    private fun submitLogin() {
        val server = serverInput.text.toString().trim()
        val user = usernameInput.text.toString().trim()
        val pwd = passwordInput.text.toString()
        errorText.visibility = View.GONE
        progressCard.visibility = View.VISIBLE
        submitBtn.isEnabled = false
        submitBtn.alpha = 0.65f

        scope.launch {
            val res = TunnelRepository.loginAccount(
                context = activity,
                serverAddr = server,
                username = user,
                password = pwd,
                onProgress = { step, label ->
                    progressText.text = label
                    stepDots.forEachIndexed { idx, v -> v.alpha = if (idx < step) 1f else 0.3f }
                }
            )
            submitBtn.isEnabled = true
            submitBtn.alpha = 1f
            progressCard.visibility = View.GONE
            if (res.isRunning) {
                onLoginSucceeded(res)
            } else {
                errorText.text = res.lastError ?: "登录失败，请检查账号密码与网络"
                errorText.visibility = View.VISIBLE
            }
        }
    }
}
