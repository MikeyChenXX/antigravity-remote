package com.jiannuoc.antigravityremote

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader

object SecureConfigStore {
    private const val PREF_NAME = "agy_secure_tunnel_prefs"
    private const val FALLBACK_PREF_NAME = "agy_tunnel_fallback_prefs"
    private const val KEY_TUNNEL_JSON = "tunnel_config_json"
    private const val KEY_LAST_SERVER_ADDR = "last_coord_server_addr"
    private const val KEY_LAST_USERNAME = "last_coord_username"
    private const val KEY_PINNED_SESSIONS = "pinned_session_ids_json"
    private const val KEY_RULE_PATHS = "saved_rule_paths_json"
    private const val KEY_WORKSPACES = "saved_workspaces_json"
    private const val KEY_SELECTED_MODEL_ID = "selected_model_id"
    private const val KEY_SELECTED_EFFORT = "selected_effort"
    private const val KEY_SELECTED_POLICY = "selected_permission_policy"
    private const val KEY_SELECTED_WORKSPACE = "selected_workspace"
    private const val KEY_SELECTED_BRANCH = "selected_branch"
    private const val KEY_PROJECT_SORT_BY_NAME = "project_sort_by_name"

    const val DEFAULT_COORD_SERVER = "47.118.28.43:51821"
    const val DEFAULT_WORKSPACE = "d:\\Antigravity远程"

    private fun openPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            context.getSharedPreferences(FALLBACK_PREF_NAME, Context.MODE_PRIVATE)
        }
    }

    fun loadConfig(context: Context): String? {
        val raw = openPrefs(context).getString(KEY_TUNNEL_JSON, null)?.trim()
        return if (raw.isNullOrEmpty()) null else raw
    }

    fun saveConfig(context: Context, json: String) {
        openPrefs(context).edit().putString(KEY_TUNNEL_JSON, json).commit()
    }

    fun clearConfig(context: Context) {
        openPrefs(context).edit().remove(KEY_TUNNEL_JSON).commit()
    }

    fun loadLastServerAddr(context: Context): String {
        val raw = openPrefs(context).getString(KEY_LAST_SERVER_ADDR, null)?.trim()
        return if (raw.isNullOrEmpty()) DEFAULT_COORD_SERVER else raw
    }

    fun saveLastServerAddr(context: Context, serverAddr: String) {
        val trimmed = serverAddr.trim()
        if (trimmed.isNotEmpty()) {
            openPrefs(context).edit().putString(KEY_LAST_SERVER_ADDR, trimmed).commit()
        }
    }

    fun loadLastUsername(context: Context): String {
        return openPrefs(context).getString(KEY_LAST_USERNAME, null)?.trim().orEmpty()
    }

    fun saveLastUsername(context: Context, username: String) {
        val trimmed = username.trim()
        if (trimmed.isNotEmpty()) {
            openPrefs(context).edit().putString(KEY_LAST_USERNAME, trimmed).commit()
        }
    }

    fun loadPinnedSessionIds(context: Context): Set<String> {
        return loadStringList(context, KEY_PINNED_SESSIONS).toSet()
    }

    fun togglePinnedSession(context: Context, sessionId: String): Set<String> {
        val clean = sessionId.trim()
        if (clean.isEmpty()) return loadPinnedSessionIds(context)
        val current = loadPinnedSessionIds(context).toMutableSet()
        if (!current.add(clean)) {
            current.remove(clean)
        }
        saveStringList(context, KEY_PINNED_SESSIONS, current.toList())
        return current
    }

    fun loadSavedRulePaths(context: Context): List<String> {
        val saved = loadStringList(context, KEY_RULE_PATHS)
        if (saved.isNotEmpty()) return saved
        return listOf(
            "d:\\Antigravity远程\\.agent\\rules\\android-ui.md",
            "~/.gemini/GEMINI.md"
        )
    }

    fun addSavedRulePath(context: Context, path: String): List<String> {
        val clean = path.trim()
        val list = loadSavedRulePaths(context).toMutableList()
        if (clean.isNotEmpty() && !list.contains(clean)) {
            list.add(0, clean)
            saveStringList(context, KEY_RULE_PATHS, list)
        }
        return list
    }

    fun loadSavedWorkspaces(context: Context): List<String> {
        val saved = loadStringList(context, KEY_WORKSPACES)
        if (saved.isNotEmpty()) return saved
        return listOf(DEFAULT_WORKSPACE)
    }

    fun addSavedWorkspace(context: Context, workspace: String): List<String> {
        val clean = workspace.trim()
        val list = loadSavedWorkspaces(context).toMutableList()
        if (clean.isNotEmpty() && !list.contains(clean)) {
            list.add(0, clean)
            saveStringList(context, KEY_WORKSPACES, list)
        }
        return list
    }

    fun loadSelectedModelId(context: Context): String =
        openPrefs(context).getString(KEY_SELECTED_MODEL_ID, null)?.trim().orEmpty()

    fun saveSelectedModelId(context: Context, modelId: String) {
        openPrefs(context).edit().putString(KEY_SELECTED_MODEL_ID, modelId.trim()).apply()
    }

    fun loadSelectedEffort(context: Context): String =
        openPrefs(context).getString(KEY_SELECTED_EFFORT, null)?.trim().orEmpty()

    fun saveSelectedEffort(context: Context, effort: String) {
        openPrefs(context).edit().putString(KEY_SELECTED_EFFORT, effort.trim()).apply()
    }

    fun loadSelectedPolicy(context: Context): String =
        openPrefs(context).getString(KEY_SELECTED_POLICY, null)?.trim().orEmpty()

    fun saveSelectedPolicy(context: Context, policy: String) {
        openPrefs(context).edit().putString(KEY_SELECTED_POLICY, policy.trim()).apply()
    }

    fun loadSelectedWorkspace(context: Context): String =
        openPrefs(context).getString(KEY_SELECTED_WORKSPACE, null)?.trim().orEmpty()

    fun saveSelectedWorkspace(context: Context, workspace: String) {
        openPrefs(context).edit().putString(KEY_SELECTED_WORKSPACE, workspace.trim()).apply()
    }

    fun loadSelectedBranch(context: Context): String =
        openPrefs(context).getString(KEY_SELECTED_BRANCH, null)?.trim().orEmpty()

    fun saveSelectedBranch(context: Context, branch: String) {
        openPrefs(context).edit().putString(KEY_SELECTED_BRANCH, branch.trim()).apply()
    }

    fun loadProjectSortByName(context: Context): Boolean =
        openPrefs(context).getBoolean(KEY_PROJECT_SORT_BY_NAME, false)

    fun saveProjectSortByName(context: Context, sortByName: Boolean) {
        openPrefs(context).edit().putBoolean(KEY_PROJECT_SORT_BY_NAME, sortByName).apply()
    }

    fun loadEmbeddedRootCA(context: Context): String {
        val resId = context.resources.getIdentifier("agy_root_ca", "raw", context.packageName)
        if (resId == 0) return ""
        return runCatching {
            context.resources.openRawResource(resId).use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText().trim()
            }
        }.getOrDefault("")
    }

    private fun loadStringList(context: Context, key: String): List<String> {
        val raw = openPrefs(context).getString(key, null)?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveStringList(context: Context, key: String, items: List<String>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        openPrefs(context).edit().putString(key, arr.toString()).commit()
    }
}
