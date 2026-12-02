package com.gtrack.map.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updatePadding
import com.gtrack.map.MainActivity
import com.gtrack.map.auth.Auth
import com.gtrack.map.databinding.ActivityAuthBinding

class AuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAuthBinding
    private var modeLogin = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val density = resources.displayMetrics.density
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            binding.authSheet.updatePadding(bottom = (36 * density).toInt() + nav.bottom)
            (binding.authSheet.layoutParams as android.widget.FrameLayout.LayoutParams)
                .bottomMargin = ime.bottom
            binding.authSheet.requestLayout()
            insets
        }

        binding.segLogin.setOnClickListener { setMode(true) }
        binding.segRegister.setOnClickListener { setMode(false) }
        binding.btnSubmit.setOnClickListener { attempt(modeLogin) }
        binding.etPassword.setOnEditorActionListener { _, _, _ ->
            attempt(modeLogin); true
        }
    }

    private fun setMode(login: Boolean) {
        modeLogin = login
        binding.segLogin.setBackgroundResource(
            if (login) com.gtrack.map.R.drawable.bg_segment_sel else 0)
        binding.segRegister.setBackgroundResource(
            if (login) 0 else com.gtrack.map.R.drawable.bg_segment_sel)
        binding.segLogin.setTextColor(getColor(com.gtrack.map.R.color.ink))
        binding.segLogin.setTypeface(null, android.graphics.Typeface.BOLD)
        binding.segRegister.setTextColor(getColor(com.gtrack.map.R.color.muted))
        binding.segRegister.setTypeface(null, android.graphics.Typeface.NORMAL)
        binding.tvSheetTitle.text = if (login) "欢迎回来" else "创建本地账号"
        binding.btnSubmit.text = if (login) "登录并进入地图" else "注册并进入地图"
    }

    private fun attempt(login: Boolean) {
        val u = binding.etUsername.text.toString()
        val p = binding.etPassword.text.toString()
        val err = if (login) Auth.login(this, u, p) else Auth.register(this, u, p)
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
