package com.gtrack.map.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.gtrack.map.MainActivity
import com.gtrack.map.auth.Auth
import com.gtrack.map.databinding.ActivityAuthBinding

class AuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAuthBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnLogin.setOnClickListener { attempt(login = true) }
        binding.btnRegister.setOnClickListener { attempt(login = false) }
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
