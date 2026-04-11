package com.syncplay.ui.auth

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.PopupMenu
import coil.load
import com.google.firebase.auth.FirebaseAuth
import com.google.android.material.imageview.ShapeableImageView
import com.syncplay.R

object ProfileManager {

    fun setupProfileHeader(activity: Activity, avatarView: ShapeableImageView) {
        val user = FirebaseAuth.getInstance().currentUser
        
        // Load user avatar
        user?.photoUrl?.let {
            avatarView.load(it) {
                crossfade(true)
                placeholder(R.drawable.ic_music_note)
            }
        }

        avatarView.setOnClickListener { view ->
            showProfileMenu(activity, view)
        }
    }

    private fun showProfileMenu(activity: Activity, view: View) {
        val popup = PopupMenu(activity, view)
        popup.menu.add("Change Profile")
        popup.menu.add("Edit Comments")
        popup.menu.add("Edit Emojis")
        popup.menu.add("Logout")
        
        popup.setOnMenuItemClickListener { item ->
            when (item.title) {
                "Logout" -> {
                    FirebaseAuth.getInstance().signOut()
                    val intent = Intent(activity, LoginActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    activity.startActivity(intent)
                    activity.finish()
                    true
                }
                "Change Profile" -> {
                    val intent = Intent(activity, SignupActivity::class.java)
                    intent.putExtra("IS_EDIT", true)
                    activity.startActivity(intent)
                    true
                }
                "Edit Comments" -> {
                    val intent = Intent(activity, com.syncplay.ui.settings.ListEditorActivity::class.java).apply {
                        putExtra("EXTRA_TITLE", "Edit Comments")
                        putExtra("EXTRA_PREF_KEY", "PREF_CUSTOM_COMMENTS")
                        putExtra("EXTRA_IS_EMOJI", false)
                    }
                    activity.startActivity(intent)
                    true
                }
                "Edit Emojis" -> {
                    val intent = Intent(activity, com.syncplay.ui.settings.ListEditorActivity::class.java).apply {
                        putExtra("EXTRA_TITLE", "Edit Emojis")
                        putExtra("EXTRA_PREF_KEY", "PREF_CUSTOM_EMOJIS")
                        putExtra("EXTRA_IS_EMOJI", true)
                    }
                    activity.startActivity(intent)
                    true
                }
                else -> false
            }
        }
        popup.show()
    }
}
