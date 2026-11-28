package com.greyhaze.medialauncher.apps

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.RecyclerView
import com.greyhaze.medialauncher.R

data class AppsDrawerAdapter(val context: Context) : RecyclerView.Adapter<AppsDrawerAdapter.ViewHolder>() {
    private val appsList: MutableList<AppInfo> = mutableListOf()

    companion object {
        private const val ACTION_WORK_APPS = "__WORK_PROFILE_APPS__"
    }

    private data class CuratedApp(
        val label: String,
        val packageName: String,
        val iconRes: Int,
        val priority: Int
    )

    init {
        val curatedApps = listOf(
            CuratedApp("Phone", "com.google.android.dialer", R.drawable.phone, 1),
            CuratedApp("Messages", "com.google.android.apps.messaging", R.drawable.messages, 2),
            CuratedApp("WhatsApp", "com.whatsapp", R.drawable.whatsapp, 3),
            CuratedApp("Podcast", "com.bambuna.podcastaddict", R.drawable.podcast, 4),
            CuratedApp("YT Music", "com.google.android.apps.youtube.music", R.drawable.music, 5),
            CuratedApp("Maps", "com.google.android.apps.maps", R.drawable.maps, 6),
            CuratedApp("Camera", "com.google.android.GoogleCamera", R.drawable.camera, 7),
            CuratedApp("Photos", "com.google.android.apps.photos", R.drawable.photos, 8),
            CuratedApp("Gmail", "com.google.android.gm", R.drawable.gmail, 9),
            CuratedApp("Work Apps", ACTION_WORK_APPS, R.drawable.work_apps, 10)
        )

        for (item in curatedApps) {
            val app = AppInfo().apply {
                label = item.label
                packageName = item.packageName
                icon = AppCompatResources.getDrawable(context, item.iconRes)
                priority = item.priority
            }
            appsList.add(app)
        }
        appsList.sortBy { it.priority }
    }

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        var textView: TextView = itemView.findViewById(R.id.tv_app_name)
        var img: ImageView = itemView.findViewById(R.id.app_icon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view: View = LayoutInflater.from(parent.context).inflate(
            R.layout.item_row_view_list,
            parent,
            false
        )
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = appsList[position]
        val appLabel = item.label.toString()
        val appPackage = item.packageName.toString()
        val appIcon = item.icon

        holder.textView.text = appLabel
        holder.img.setImageDrawable(appIcon)
        val launchApp = View.OnClickListener {
            if (appPackage == ACTION_WORK_APPS) {
                showWorkProfileAppsDialog()
            } else {
                val intent = context.packageManager.getLaunchIntentForPackage(appPackage)
                if (intent != null) {
                    context.startActivity(intent)
                } else {
                    Toast.makeText(context, "$appLabel is not installed", Toast.LENGTH_SHORT).show()
                }
            }
        }
        holder.img.setOnClickListener(launchApp)
        holder.textView.setOnClickListener(launchApp)
        holder.itemView.setOnClickListener(launchApp)
    }

    private data class WorkAppEntry(
        val label: String,
        val activityInfo: LauncherActivityInfo?,
        val userHandle: UserHandle?,
        val fallbackPackage: String? = null
    )

    private fun showWorkProfileAppsDialog() {
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        val entries = mutableListOf<WorkAppEntry>()

        // Also include Amazon Paging (com.amazon.sos) at top if installed on personal profile
        try {
            val sosInfo = context.packageManager.getApplicationInfo("com.amazon.sos", 0)
            val sosLabel = context.packageManager.getApplicationLabel(sosInfo).toString()
            entries.add(WorkAppEntry("$sosLabel (Paging)", null, null, "com.amazon.sos"))
        } catch (_: Exception) {
        }

        if (launcherApps != null && userManager != null) {
            val myUser = Process.myUserHandle()
            val profiles = userManager.userProfiles.filter { it != myUser }
            for (profile in profiles) {
                try {
                    val acts = launcherApps.getActivityList(null, profile)
                        .sortedBy { it.label.toString().lowercase() }
                    for (act in acts) {
                        entries.add(WorkAppEntry(act.label.toString(), act, profile, null))
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (entries.isEmpty()) {
            Toast.makeText(
                context,
                "Work profile is paused or empty. Opening Settings...",
                Toast.LENGTH_SHORT
            ).show()
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
            return
        }

        val labels = entries.map { it.label }.toTypedArray()
        val adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, labels)

        AlertDialog.Builder(context)
            .setTitle("Work & Paging Apps")
            .setAdapter(adapter) { _, which ->
                val chosen = entries[which]
                if (chosen.fallbackPackage != null) {
                    val intent = context.packageManager.getLaunchIntentForPackage(chosen.fallbackPackage)
                    if (intent != null) {
                        context.startActivity(intent)
                    }
                } else if (chosen.activityInfo != null && chosen.userHandle != null) {
                    try {
                        launcherApps?.startMainActivity(
                            chosen.activityInfo.componentName,
                            chosen.userHandle,
                            null,
                            null
                        )
                    } catch (e: Exception) {
                        Toast.makeText(context, "Could not launch ${chosen.label}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun getItemCount(): Int {
        return appsList.size
    }
}
