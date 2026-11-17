package com.jiannuoc.antigravityremote

import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject

data class WebConversationSummary(
    val id: String,
    val title: String,
    val href: String,
    val projectName: String,
    val projectPath: String,
    val branch: String,
    val updatedTime: String,
    val active: Boolean,
    val unread: Boolean,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val blockerKind: String = ""
)

data class WebProjectSummary(
    val id: String,
    val name: String,
    val path: String,
    val branches: List<String>
)

data class WebAgentSummary(
    val id: String,
    val name: String,
    val scope: String,
    val description: String
)

data class WebBlockerOption(
    val label: String,
    val checked: Boolean
)

data class WebBlockerState(
    val kind: String, // "plan" | "cmd" | "ask" | "oauth"
    val title: String,
    val subtitle: String,
    val commandText: String,
    val isMultiSelect: Boolean,
    val options: List<WebBlockerOption>,
    val buttons: List<String>
)

data class WebArtifactItem(
    val title: String,
    val kind: String,
    val index: Int
)

data class WebSubagentItem(
    val name: String,
    val role: String,
    val model: String,
    val stateZh: String
)

data class WebBgTaskItem(
    val id: String,
    val title: String,
    val running: Boolean
)

data class WebTurnStep(
    val kind: String,
    val title: String,
    val detail: String,
    val snippet: String,
    val done: Boolean
)

data class WebContentBlock(
    val type: String, // "heading" | "paragraph" | "code" | "list" | "quote"
    val text: String,
    val lang: String = "",
    val level: Int = 0,
    val ordered: Boolean = false,
    val items: List<String> = emptyList()
)

data class WebConversationTurn(
    val id: String,
    val role: String, // "user" | "assistant"
    val text: String,
    val time: String,
    val chips: List<String> = emptyList(),
    val queued: Boolean = false,
    val steps: List<WebTurnStep> = emptyList(),
    val blocks: List<WebContentBlock> = emptyList(),
    val artifacts: List<WebArtifactItem> = emptyList(),
    val userTurnIndex: Int = -1
)

data class WebBridgeSnapshot(
    val route: String = "/",
    val cascadeId: String = "",
    val title: String = "Antigravity 会话",
    val workspace: String = "",
    val branch: String = "",
    val homeDir: String = "",
    val streaming: Boolean = false,
    val isConversationLoading: Boolean = false,
    val hasOlderMessages: Boolean = false,
    val composerReady: Boolean = false,
    val activeModel: String = "",
    val activeEffort: String = "",
    val activePolicy: String = "Auto",
    val activeAgent: String = "",
    val userEmail: String = "",
    val userMessageCount: Int = 0,
    val projects: List<WebProjectSummary> = emptyList(),
    val conversations: List<WebConversationSummary> = emptyList(),
    val modelsFromStore: List<RemoteModelGroup> = emptyList(),
    val agents: List<WebAgentSummary> = emptyList(),
    val turns: List<WebConversationTurn> = emptyList(),
    val blocker: WebBlockerState? = null,
    val artifacts: List<WebArtifactItem> = emptyList(),
    val subagents: List<WebSubagentItem> = emptyList(),
    val bgTasks: List<WebBgTaskItem> = emptyList()
)

class AgyWebBridge(
    private val onStateChanged: (WebBridgeSnapshot) -> Unit,
    private val onBridgeToast: (String) -> Unit
) {
    @JavascriptInterface
    fun onBridgeState(rawJson: String) {
        val snap = runCatching { parseSnapshot(rawJson) }.getOrNull() ?: return
        onStateChanged(snap)
    }

    @JavascriptInterface
    fun onToast(message: String) {
        if (message.isNotBlank()) {
            onBridgeToast(message)
        }
    }

    private fun parseSnapshot(rawJson: String): WebBridgeSnapshot {
        val obj = JSONObject(rawJson)

        val projects = mutableListOf<WebProjectSummary>()
        val projArr = obj.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until projArr.length()) {
            val p = projArr.optJSONObject(i) ?: continue
            val name = p.optString("name").trim()
            val path = p.optString("path").trim()
            if (name.isEmpty() && path.isEmpty()) continue
            val branchArr = p.optJSONArray("branches") ?: JSONArray()
            val branches = buildList {
                for (j in 0 until branchArr.length()) {
                    val br = branchArr.optString(j).trim()
                    if (br.isNotEmpty() && !contains(br)) add(br)
                }
            }
            projects.add(
                WebProjectSummary(
                    id = p.optString("id").ifBlank { path.ifBlank { name } },
                    name = name.ifBlank { path.substringAfterLast('\\').substringAfterLast('/') },
                    path = path,
                    branches = branches.ifEmpty { listOf("main") }
                )
            )
        }

        val convs = mutableListOf<WebConversationSummary>()
        val convArr = obj.optJSONArray("conversations") ?: JSONArray()
        for (i in 0 until convArr.length()) {
            val c = convArr.optJSONObject(i) ?: continue
            val t = c.optString("title").trim()
            val id = c.optString("id").trim()
            val href = c.optString("href").trim()
            if (t.isNotEmpty() && (id.isNotEmpty() || href.isNotEmpty())) {
                convs.add(
                    WebConversationSummary(
                        id = id.ifBlank { href.removePrefix("/c/") },
                        title = t,
                        href = href.ifBlank { "/c/$id" },
                        projectName = c.optString("projectName").trim(),
                        projectPath = c.optString("projectPath").trim(),
                        branch = c.optString("branch").trim(),
                        updatedTime = c.optString("updatedTime").trim(),
                        active = c.optBoolean("active", false),
                        unread = c.optBoolean("unread", false),
                        pinned = c.optBoolean("pinned", false),
                        archived = c.optBoolean("archived", false),
                        blockerKind = c.optString("blockerKind", "").trim()
                    )
                )
            }
        }

        val rawModelArr = obj.optJSONArray("rawModelConfigs") ?: JSONArray()
        val storeModels = AgyApiClient.parseModelConfigArray(rawModelArr)

        val agents = mutableListOf<WebAgentSummary>()
        val agentArr = obj.optJSONArray("agents") ?: JSONArray()
        for (i in 0 until agentArr.length()) {
            val a = agentArr.optJSONObject(i) ?: continue
            val name = a.optString("name").trim()
            if (name.isNotEmpty()) {
                agents.add(
                    WebAgentSummary(
                        id = a.optString("id").ifBlank { name },
                        name = name,
                        scope = a.optString("scope", "工作区").ifBlank { "工作区" },
                        description = a.optString("description", "").trim()
                    )
                )
            }
        }

        val turns = mutableListOf<WebConversationTurn>()
        val turnsArr = obj.optJSONArray("turns") ?: JSONArray()
        for (i in 0 until turnsArr.length()) {
            val tu = turnsArr.optJSONObject(i) ?: continue
            val role = tu.optString("role", "assistant").ifBlank { "assistant" }
            val chipsArr = tu.optJSONArray("chips") ?: JSONArray()
            val chips = buildList {
                for (j in 0 until chipsArr.length()) {
                    val ch = chipsArr.optString(j).trim()
                    if (ch.isNotEmpty()) add(ch)
                }
            }
            val stepsArr = tu.optJSONArray("steps") ?: JSONArray()
            val steps = buildList {
                for (j in 0 until stepsArr.length()) {
                    val s = stepsArr.optJSONObject(j) ?: continue
                    val stTitle = s.optString("title").trim()
                    if (stTitle.isNotEmpty()) {
                        add(
                            WebTurnStep(
                                kind = s.optString("kind", "step"),
                                title = stTitle,
                                detail = s.optString("detail", "").trim(),
                                snippet = s.optString("snippet", "").trim(),
                                done = s.optBoolean("done", true)
                            )
                        )
                    }
                }
            }
            val blocksArr = tu.optJSONArray("blocks") ?: JSONArray()
            val blocks = buildList {
                for (j in 0 until blocksArr.length()) {
                    val b = blocksArr.optJSONObject(j) ?: continue
                    val bType = b.optString("type", "paragraph")
                    val bText = b.optString("text", "")
                    val bItemsArr = b.optJSONArray("items") ?: JSONArray()
                    val bItems = buildList {
                        for (k in 0 until bItemsArr.length()) {
                            val itStr = bItemsArr.optString(k).trim()
                            if (itStr.isNotEmpty()) add(itStr)
                        }
                    }
                    if (bText.isNotBlank() || bItems.isNotEmpty()) {
                        add(
                            WebContentBlock(
                                type = bType,
                                text = bText,
                                lang = b.optString("lang", "").trim(),
                                level = b.optInt("level", 0),
                                ordered = b.optBoolean("ordered", false),
                                items = bItems
                            )
                        )
                    }
                }
            }
            val turnArtsArr = tu.optJSONArray("artifacts") ?: JSONArray()
            val turnArts = buildList {
                for (j in 0 until turnArtsArr.length()) {
                    val a = turnArtsArr.optJSONObject(j) ?: continue
                    val at = a.optString("title").trim()
                    if (at.isNotEmpty()) {
                        add(
                            WebArtifactItem(
                                title = at,
                                kind = a.optString("kind", "artifact"),
                                index = a.optInt("index", j)
                            )
                        )
                    }
                }
            }
            turns.add(
                WebConversationTurn(
                    id = tu.optString("id").ifBlank { "turn-$i" },
                    role = role,
                    text = tu.optString("text", ""),
                    time = tu.optString("time", "").trim(),
                    chips = chips,
                    queued = tu.optBoolean("queued", false),
                    steps = steps,
                    blocks = blocks,
                    artifacts = turnArts,
                    userTurnIndex = tu.optInt("userTurnIndex", -1)
                )
            )
        }

        val blockerObj = obj.optJSONObject("blocker")
        val blocker = if (blockerObj != null && blockerObj.optString("kind").isNotEmpty()) {
            val opts = mutableListOf<WebBlockerOption>()
            val optArr = blockerObj.optJSONArray("options") ?: JSONArray()
            for (i in 0 until optArr.length()) {
                val o = optArr.optJSONObject(i) ?: continue
                opts.add(WebBlockerOption(label = o.optString("label"), checked = o.optBoolean("checked", false)))
            }
            val btns = mutableListOf<String>()
            val btnArr = blockerObj.optJSONArray("buttons") ?: JSONArray()
            for (i in 0 until btnArr.length()) {
                btns.add(btnArr.optString(i))
            }
            WebBlockerState(
                kind = blockerObj.optString("kind"),
                title = blockerObj.optString("title"),
                subtitle = blockerObj.optString("subtitle"),
                commandText = blockerObj.optString("commandText"),
                isMultiSelect = blockerObj.optBoolean("isMultiSelect", false),
                options = opts,
                buttons = btns
            )
        } else {
            null
        }

        val artifacts = mutableListOf<WebArtifactItem>()
        val artArr = obj.optJSONArray("artifacts") ?: JSONArray()
        for (i in 0 until artArr.length()) {
            val a = artArr.optJSONObject(i) ?: continue
            artifacts.add(
                WebArtifactItem(
                    title = a.optString("title"),
                    kind = a.optString("kind", "artifact"),
                    index = a.optInt("index", i)
                )
            )
        }

        val subagents = mutableListOf<WebSubagentItem>()
        val saArr = obj.optJSONArray("subagents") ?: JSONArray()
        for (i in 0 until saArr.length()) {
            val s = saArr.optJSONObject(i) ?: continue
            val name = s.optString("name").trim()
            if (name.isNotEmpty()) {
                subagents.add(
                    WebSubagentItem(
                        name = name,
                        role = s.optString("role").trim(),
                        model = s.optString("model").trim(),
                        stateZh = s.optString("stateZh", "运行中").ifBlank { "运行中" }
                    )
                )
            }
        }

        val bgTasks = mutableListOf<WebBgTaskItem>()
        val tkArr = obj.optJSONArray("bgTasks") ?: JSONArray()
        for (i in 0 until tkArr.length()) {
            val t = tkArr.optJSONObject(i) ?: continue
            val title = t.optString("title").trim()
            if (title.isNotEmpty()) {
                bgTasks.add(
                    WebBgTaskItem(
                        id = t.optString("id").ifBlank { "task-$i" },
                        title = title,
                        running = t.optBoolean("running", true)
                    )
                )
            }
        }

        return WebBridgeSnapshot(
            route = obj.optString("route", "/"),
            cascadeId = obj.optString("cascadeId", ""),
            title = obj.optString("title", "Antigravity 会话").ifBlank { "Antigravity 会话" },
            workspace = obj.optString("workspace", ""),
            branch = obj.optString("branch", ""),
            homeDir = obj.optString("homeDir", ""),
            streaming = obj.optBoolean("streaming", false),
            isConversationLoading = obj.optBoolean("isConversationLoading", false),
            hasOlderMessages = obj.optBoolean("hasOlderMessages", false),
            composerReady = obj.optBoolean("composerReady", false),
            activeModel = obj.optString("activeModel", ""),
            activeEffort = obj.optString("activeEffort", ""),
            activePolicy = obj.optString("activePolicy", "Auto").ifBlank { "Auto" },
            activeAgent = obj.optString("activeAgent", ""),
            userEmail = obj.optString("userEmail", ""),
            userMessageCount = obj.optInt("userMessageCount", 0),
            projects = projects,
            conversations = convs,
            modelsFromStore = storeModels,
            agents = agents,
            turns = turns,
            blocker = blocker,
            artifacts = artifacts,
            subagents = subagents,
            bgTasks = bgTasks
        )
    }

    companion object {
        const val BRIDGE_NAME = "AgyNativeBridge"

        fun installDocumentStart(webView: WebView) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching {
                    WebViewCompat.addDocumentStartJavaScript(webView, DOC_START_SCRIPT, setOf("*"))
                }
            }
        }

        fun install(webView: WebView) {
            webView.evaluateJavascript(DOC_START_SCRIPT, null)
            webView.evaluateJavascript(INSTALL_SCRIPT, null)
        }

        fun refreshSnapshot(webView: WebView) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.emitNow();", null)
        }

        fun sendMessage(webView: WebView, text: String) {
            val quoted = JSONObject.quote(text)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.sendMessage($quoted);", null)
        }

        fun stopGeneration(webView: WebView) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.stopGeneration();", null)
        }

        fun undoLastUserMessage(webView: WebView) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.undoLastMessage();", null)
        }

        fun undoTurnAt(webView: WebView, userTurnIndex: Int) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.undoTurnAt($userTurnIndex);", null)
        }

        fun loadOlderMessages(webView: WebView) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.loadOlderMessages();", null)
        }

        fun resolveBlocker(
            webView: WebView,
            kind: String,
            decision: String,
            extraText: String = "",
            selectedIndices: List<Int> = emptyList()
        ) {
            val idxArr = JSONArray(selectedIndices).toString()
            val script = "window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.resolveBlocker(" +
                JSONObject.quote(kind) + "," +
                JSONObject.quote(decision) + "," +
                JSONObject.quote(extraText) + "," +
                idxArr + ");"
            webView.evaluateJavascript(script, null)
        }

        fun startNewConversation(
            webView: WebView,
            workspacePath: String,
            branch: String = "",
            customAgent: String = ""
        ) {
            val script = "window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.startNewConversation(" +
                JSONObject.quote(workspacePath) + "," +
                JSONObject.quote(branch) + "," +
                JSONObject.quote(customAgent) + ");"
            webView.evaluateJavascript(script, null)
        }

        fun openConversation(webView: WebView, conversationId: String, hrefOrPath: String) {
            val script = "window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.openConversation(" +
                JSONObject.quote(conversationId) + "," +
                JSONObject.quote(hrefOrPath) + ");"
            webView.evaluateJavascript(script, null)
        }

        fun openConversation(webView: WebView, hrefOrPath: String) {
            val quoted = JSONObject.quote(hrefOrPath)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.navigateTo($quoted);", null)
        }

        fun openArtifact(webView: WebView, index: Int) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.openArtifact($index);", null)
        }

        fun triggerConvAction(webView: WebView, action: String, arg: String = "") {
            val script = "window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.convAction(" +
                JSONObject.quote(action) + "," + JSONObject.quote(arg) + ");"
            webView.evaluateJavascript(script, null)
        }

        fun selectModelAndEffort(
            webView: WebView,
            baseModelLabel: String,
            exactCombinedLabel: String,
            effortKey: String
        ) {
            val script = "window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.selectModelAndEffort(" +
                JSONObject.quote(baseModelLabel) + "," +
                JSONObject.quote(exactCombinedLabel) + "," +
                JSONObject.quote(effortKey) + ");"
            webView.evaluateJavascript(script, null)
        }

        fun setExecutionPolicy(webView: WebView, policyKey: String) {
            val quoted = JSONObject.quote(policyKey)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.setPolicy($quoted);", null)
        }

        fun selectCustomAgent(webView: WebView, agentName: String) {
            val quoted = JSONObject.quote(agentName)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.selectAgent($quoted);", null)
        }

        fun openAuxPaneItem(webView: WebView, kind: String) {
            val quoted = JSONObject.quote(kind)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.openAuxItem($quoted);", null)
        }

        fun selectModelOrAgent(webView: WebView, label: String) {
            val quoted = JSONObject.quote(label)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.pickMenuLabel($quoted);", null)
        }

        internal val DOC_START_SCRIPT: String = """
(function() {
  if (!window.__agyRpcCache) {
    window.__agyRpcCache = {
      projects: {},
      conversations: {},
      trajectories: {},
      homeDir: "",
      userStatus: null
    };
  }

  try {
    var keys = ["theme", "ui-theme", "vite-ui-theme", "color-theme", "agy-theme", "preferred-theme"];
    for (var i = 0; i < keys.length; i++) {
      if (window.localStorage) window.localStorage.setItem(keys[i], "light");
    }
  } catch (e) {}

  if (!window.__agyDesktopMediaPatched) {
    window.__agyDesktopMediaPatched = true;
    try {
      if (typeof Navigator !== "undefined" && Navigator.prototype) {
        Object.defineProperty(Navigator.prototype, "maxTouchPoints", {
          configurable: true,
          get: function() { return 0; }
        });
      }
    } catch (e) {}
    try {
      if (window.navigator) {
        Object.defineProperty(window.navigator, "maxTouchPoints", {
          configurable: true,
          get: function() { return 0; }
        });
      }
    } catch (e) {}

    var origMatchMedia = typeof window.matchMedia === "function" ? window.matchMedia.bind(window) : null;
    if (origMatchMedia) {
      window.matchMedia = function(query) {
        var q = String(query || "").toLowerCase();
        var res = origMatchMedia(query);
        var overrideVal = null;
        if (q.indexOf("pointer") >= 0 && q.indexOf("coarse") >= 0) {
          overrideVal = false;
        } else if (q.indexOf("hover") >= 0 && q.indexOf("none") >= 0) {
          overrideVal = false;
        } else if ((q.indexOf("pointer") >= 0 && q.indexOf("fine") >= 0) || (q.indexOf("hover") >= 0 && q.indexOf("hover") >= 0)) {
          overrideVal = true;
        } else if (q.indexOf("min-width") >= 0) {
          var mm = q.match(/min-width\s*:\s*(\d+)px/);
          if (mm && Number(mm[1]) <= 1080) overrideVal = true;
        } else if (q.indexOf("max-width") >= 0) {
          var mx = q.match(/max-width\s*:\s*(\d+)px/);
          if (mx && Number(mx[1]) <= 1024) overrideVal = false;
        }
        if (overrideVal === null) return res;
        return {
          matches: overrideVal,
          media: query,
          onchange: null,
          addListener: function() {},
          removeListener: function() {},
          addEventListener: function() {},
          removeEventListener: function() {},
          dispatchEvent: function() { return false; }
        };
      };
    }
  }

  function uriToPath(raw) {
    if (!raw || typeof raw !== "string") return "";
    var s = raw.trim();
    if (s.toLowerCase().indexOf("file://") !== 0) return s;
    try {
      var u = new URL(s);
      var p = decodeURIComponent(u.pathname || "");
      if (u.host && p.length > 1) {
        return "\\\\" + u.host + p.replace(/\//g, "\\");
      }
      var m = /^\/([a-zA-Z]):(.*)$/.exec(p);
      if (m) {
        return m[1].toLowerCase() + ":" + (m[2] ? m[2].replace(/\//g, "\\") : "\\");
      }
      return p || s;
    } catch (e) {
      return s.replace(/^file:\/\/\//i, "").replace(/\//g, "\\");
    }
  }
  window.__agyUriToPath = uriToPath;

  function addCachedProject(name, path, branches) {
    var p = uriToPath(path || "");
    var n = String(name || "").trim();
    if (!n && p) {
      var norm = p.replace(/\\/g, "/").replace(/\/+$/, "");
      var parts = norm.split("/");
      n = parts[parts.length - 1] || p;
    }
    if (!n && !p) return;
    if (n === "outside-of-project" || p === "outside-of-project") return;
    var key = (p || n).toLowerCase();
    var existing = window.__agyRpcCache.projects[key];
    var cleanBranches = [];
    if (Array.isArray(branches)) {
      for (var i = 0; i < branches.length; i++) {
        var b = String(branches[i] || "").trim();
        if (b && cleanBranches.indexOf(b) < 0) cleanBranches.push(b);
      }
    }
    if (!existing) {
      window.__agyRpcCache.projects[key] = {
        id: p || n,
        name: n,
        path: p,
        branches: cleanBranches.length ? cleanBranches : ["main"]
      };
    } else {
      if (!existing.path && p) existing.path = p;
      if (!existing.name && n) existing.name = n;
      for (var j = 0; j < cleanBranches.length; j++) {
        if (existing.branches.indexOf(cleanBranches[j]) < 0) existing.branches.push(cleanBranches[j]);
      }
    }
  }

  function extractStepText(items) {
    if (!Array.isArray(items)) return "";
    var parts = [];
    for (var i = 0; i < items.length; i++) {
      var it = items[i];
      if (!it) continue;
      if (typeof it === "string") parts.push(it);
      else if (typeof it.text === "string") parts.push(it.text);
      else if (it.item && typeof it.item.text === "string") parts.push(it.item.text);
      else if (it.file && it.file.absoluteUri) parts.push("@" + uriToPath(it.file.absoluteUri));
    }
    return parts.join(" ").trim();
  }

  function parseTrajectorySteps(rawSteps) {
    if (!Array.isArray(rawSteps) || rawSteps.length === 0) return [];
    var turns = [];
    var curAssistant = null;
    var uIdx = 0;

    function flushAssistant() {
      if (curAssistant && (curAssistant.text || curAssistant.steps.length)) {
        turns.push(curAssistant);
      }
      curAssistant = null;
    }

    for (var i = 0; i < rawSteps.length; i++) {
      var st = rawSteps[i];
      if (!st || typeof st !== "object") continue;
      var typeStr = String(st.type || st.stepType || "").toUpperCase();
      var ui = st.userInput || st.user_input;
      if (ui || typeStr.indexOf("USER_INPUT") >= 0) {
        flushAssistant();
        var uText = extractStepText(ui && ui.items) || (ui && (ui.userResponse || ui.text)) || st.text || "";
        if (uText) {
          turns.push({
            id: "rpc-u-" + uIdx,
            role: "user",
            text: String(uText).trim(),
            time: "",
            chips: [],
            queued: false,
            steps: [],
            blocks: [],
            artifacts: [],
            userTurnIndex: uIdx
          });
          uIdx++;
        }
        continue;
      }

      if (!curAssistant) {
        curAssistant = {
          id: "rpc-a-" + i,
          role: "assistant",
          text: "",
          time: "",
          chips: [],
          queued: false,
          steps: [],
          blocks: [],
          artifacts: [],
          userTurnIndex: -1
        };
      }

      var pr = st.plannerResponse || st.planner_response;
      if (pr) {
        if (pr.thinking) {
          curAssistant.steps.push({
            kind: "thought",
            title: "深度思考与推理",
            detail: String(pr.thinking).slice(0, 140),
            snippet: "",
            done: true
          });
        }
        var respTxt = pr.response || pr.modifiedResponse || pr.text || "";
        if (respTxt) {
          curAssistant.text = curAssistant.text ? (curAssistant.text + "\n\n" + respTxt) : String(respTxt);
        }
        if (Array.isArray(pr.toolCalls)) {
          for (var tc = 0; tc < pr.toolCalls.length; tc++) {
            var call = pr.toolCalls[tc];
            if (call && call.name) {
              curAssistant.steps.push({
                kind: "tool",
                title: "调用工具 · " + String(call.name),
                detail: String(call.argumentsJson || "").slice(0, 120),
                snippet: "",
                done: true
              });
            }
          }
        }
      } else {
        var rc = st.runCommand || st.run_command;
        var vf = st.viewFile || st.view_file;
        var ef = st.replaceFileContent || st.writeToFile || st.editFile;
        if (rc && (rc.command || rc.commandLine)) {
          curAssistant.steps.push({
            kind: "command",
            title: "执行终端命令",
            detail: String(rc.command || rc.commandLine).slice(0, 140),
            snippet: "",
            done: String(st.status || "").toUpperCase().indexOf("DONE") >= 0
          });
        } else if (vf && (vf.absolutePathUri || vf.path)) {
          curAssistant.steps.push({
            kind: "read",
            title: "读取文件",
            detail: uriToPath(String(vf.absolutePathUri || vf.path)),
            snippet: "",
            done: true
          });
        } else if (ef && (ef.targetFile || ef.path)) {
          curAssistant.steps.push({
            kind: "edit",
            title: "修改文件",
            detail: uriToPath(String(ef.targetFile || ef.path)),
            snippet: "",
            done: true
          });
        }
      }
    }
    flushAssistant();
    return turns;
  }

  function recordRpcTrajectory(cid, obj) {
    if (!cid || !obj || typeof obj !== "object") return;
    var projPath = "";
    var projName = "";
    var br = obj.gitBranch || obj.branchName || obj.branch || "";

    var wsArr = obj.workspaces || obj.workspaceInfos || [];
    if (Array.isArray(wsArr) && wsArr.length > 0) {
      var w0 = wsArr[0];
      if (w0 && typeof w0 === "object") {
        projPath = uriToPath(w0.workspaceFolderAbsoluteUri || w0.uri || w0.path || w0.fsPath || "");
        projName = (w0.repository && w0.repository.computedName) || w0.name || "";
        if (!br) br = w0.branchName || w0.gitBranch || "";
      } else if (typeof w0 === "string") {
        projPath = uriToPath(w0);
      }
    }
    if (!projPath && (obj.workspaceUri || obj.workspacePath || obj.projectPath || obj.projectUri)) {
      projPath = uriToPath(String(obj.workspaceUri || obj.workspacePath || obj.projectPath || obj.projectUri));
    }
    if (!projName && projPath) {
      var segs = projPath.replace(/\\/g, "/").replace(/\/+$/, "").split("/");
      projName = segs[segs.length - 1] || projPath;
    }
    if (projPath || projName) {
      addCachedProject(projName, projPath, br ? [br] : []);
    }

    var rawTitle = obj.summary || obj.title || obj.name || obj.label || "";
    var parsedTurns = parseTrajectorySteps(obj.steps || (obj.trajectory && obj.trajectory.steps));
    if (!rawTitle && parsedTurns.length > 0) {
      for (var t = 0; t < parsedTurns.length; t++) {
        if (parsedTurns[t].role === "user" && parsedTurns[t].text) {
          rawTitle = parsedTurns[t].text.slice(0, 60);
          break;
        }
      }
    }

    var prev = window.__agyRpcCache.conversations[cid] || {};
    var cleanTitle = String(rawTitle || prev.title || ("会话 " + cid.slice(0, 8))).trim();
    window.__agyRpcCache.conversations[cid] = {
      id: cid,
      title: cleanTitle,
      href: "/c/" + cid,
      projectName: String(projName || prev.projectName || ""),
      projectPath: String(projPath || prev.projectPath || ""),
      branch: String(br || prev.branch || ""),
      updatedTime: String(obj.lastModifiedTime || obj.updatedAt || prev.updatedTime || ""),
      active: (window.location.pathname || "") === ("/c/" + cid),
      unread: Boolean(obj.hasUnread || obj.unread || prev.unread),
      pinned: Boolean(obj.isPinned || obj.pinned || prev.pinned),
      archived: Boolean(obj.isArchived || obj.archived || obj.deleted)
    };

    if (parsedTurns.length > 0) {
      window.__agyRpcCache.trajectories[cid] = parsedTurns;
    }
  }

  function scanRpcObject(node, depth, keyHint) {
    if (!node || typeof node !== "object" || depth > 8) return;
    if (Array.isArray(node)) {
      var limit = Math.min(node.length, 300);
      for (var i = 0; i < limit; i++) {
        scanRpcObject(node[i], depth + 1, keyHint);
      }
      return;
    }

    if (typeof node.homeDirUri === "string" && node.homeDirUri) {
      window.__agyRpcCache.homeDir = uriToPath(node.homeDirUri);
    }
    if (node.cascadeModelConfigData && Array.isArray(node.cascadeModelConfigData.clientModelConfigs)) {
      window.__agyRpcCache.userStatus = node;
    }

    var cid = node.cascadeId || node.trajectoryId;
    if (typeof cid === "string" && cid.length >= 6) {
      recordRpcTrajectory(cid, node);
    } else if (keyHint && /^[0-9a-f]{8}-[0-9a-f-]{12,}$/i.test(keyHint) &&
        (node.summary !== undefined || node.workspaces !== undefined || node.stepCount !== undefined || node.lastModifiedTime !== undefined)) {
      recordRpcTrajectory(keyHint, node);
    }

    if ((node.workspaceFolderAbsoluteUri || node.workspaceUri || node.uri || node.fsPath) && !node.steps &&
        (keyHint === "workspaces" || keyHint === "workspaceFolders" || keyHint === "workspaceInfos" || keyHint === "projects" ||
         typeof node.workspaceFolderAbsoluteUri === "string" || typeof node.workspaceUri === "string")) {
      addCachedProject(
        node.displayName || node.name || (node.repository && node.repository.computedName) || "",
        node.workspaceFolderAbsoluteUri || node.workspaceUri || node.fsPath || node.path || node.uri,
        node.branchName ? [node.branchName] : (node.branches || [])
      );
    }

    var keys = Object.keys(node);
    var kLimit = Math.min(keys.length, 150);
    for (var k = 0; k < kLimit; k++) {
      var key = keys[k];
      var val = node[key];
      if (!val || typeof val !== "object") continue;
      if (key === "workspaces" || key === "workspaceFolders" || key === "workspaceInfos" || key === "projects") {
        if (Array.isArray(val)) {
          for (var w = 0; w < Math.min(val.length, 100); w++) {
            var wi = val[w];
            if (typeof wi === "string") addCachedProject("", wi, []);
            else if (wi && typeof wi === "object") {
              var po = wi.project || wi;
              addCachedProject(
                po.displayName || po.name || po.label || (po.repository && po.repository.computedName) || "",
                po.workspaceFolderAbsoluteUri || po.workspaceUri || po.fsPath || po.path || po.uri || "",
                po.branches || (po.branchName ? [po.branchName] : [])
              );
            }
          }
        }
      }
      scanRpcObject(val, depth + 1, key);
    }
  }

  function ingestRawJsonText(raw) {
    if (!raw || typeof raw !== "string" || raw.length < 16) return;
    if (raw.length < 180 && (raw.indexOf("\"pong\"") >= 0 || raw.indexOf("\"ping\"") >= 0)) return;
    if (raw.indexOf("cascade") < 0 && raw.indexOf("trajectory") < 0 && raw.indexOf("workspace") < 0 &&
        raw.indexOf("project") < 0 && raw.indexOf("homeDir") < 0 && raw.indexOf("userStatus") < 0) {
      return;
    }
    try {
      var parsed = JSON.parse(raw);
      scanRpcObject(parsed, 0, "");
      if (window.__agyWorkBuddyBridge && typeof window.__agyWorkBuddyBridge.emitNow === "function") {
        window.__agyWorkBuddyBridge.emitNow();
      }
    } catch (e) {}
  }

  function decodeAndIngest(data) {
    if (typeof data === "string") {
      ingestRawJsonText(data);
      return;
    }
    try {
      if (data instanceof ArrayBuffer || ArrayBuffer.isView(data)) {
        if (typeof TextDecoder !== "function") return;
        var u8 = data instanceof ArrayBuffer ? new Uint8Array(data) : new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
        if (u8.byteLength < 16 || u8.byteLength > 16 * 1024 * 1024) return;
        var text = new TextDecoder("utf-8", { fatal: false }).decode(u8);
        var startIdx = text.indexOf("{");
        if (startIdx >= 0) ingestRawJsonText(text.slice(startIdx));
      }
    } catch (e) {}
  }

  if (!window.__agyWsRpcWrapped && typeof window.WebSocket === "function") {
    window.__agyWsRpcWrapped = true;
    try {
      var NativeWS = window.WebSocket;
      if (typeof window.Proxy === "function" && window.Reflect && typeof window.Reflect.construct === "function") {
        window.WebSocket = new Proxy(NativeWS, {
          construct: function(target, args, newTarget) {
            var ws = window.Reflect.construct(target, args, newTarget);
            try {
              ws.addEventListener("message", function(ev) {
                if (ev && ev.data) decodeAndIngest(ev.data);
              });
            } catch (e) {}
            return ws;
          }
        });
      }
    } catch (e) {}
  }

  if (!window.__agyFetchRpcWrapped && typeof window.fetch === "function") {
    window.__agyFetchRpcWrapped = true;
    var origFetch = window.fetch;
    window.fetch = function(input, init) {
      var p = origFetch.apply(this || window, arguments);
      try {
        var reqUrl = typeof input === "string" ? input : (input && input.url) || "";
        if (reqUrl.indexOf("LanguageServerService") >= 0 || reqUrl.indexOf("/__agy/api/") >= 0) {
          p.then(function(res) {
            try {
              if (!res || !res.ok || typeof res.clone !== "function") return;
              var ct = (res.headers && res.headers.get && res.headers.get("content-type")) || "";
              if (ct.toLowerCase().indexOf("json") >= 0 || !ct) {
                res.clone().text().then(ingestRawJsonText, function() {});
              }
            } catch (e) {}
          }, function() {});
        }
      } catch (e) {}
      return p;
    };
  }
})();
        """.trimIndent()

        internal val INSTALL_SCRIPT_A: String = """
(function() {
  if (window.__agyWorkBuddyBridge) {
    window.__agyWorkBuddyBridge.emitNow();
    return;
  }

  function enforceLightTheme() {
    try {
      var keys = ["theme", "ui-theme", "vite-ui-theme", "color-theme", "agy-theme", "preferred-theme"];
      for (var i = 0; i < keys.length; i++) {
        if (window.localStorage) {
          window.localStorage.setItem(keys[i], "light");
        }
      }
      var root = document.documentElement;
      if (root) {
        root.classList.remove("dark");
        root.classList.add("light");
        root.setAttribute("data-theme", "light");
        root.style.colorScheme = "light";
      }
      if (document.body) {
        document.body.classList.remove("dark");
        document.body.classList.add("light");
        document.body.setAttribute("data-theme", "light");
        document.body.style.colorScheme = "light";
      }
    } catch (e) {}
  }

  enforceLightTheme();

  function uriToPath(raw) {
    if (typeof window.__agyUriToPath === "function") return window.__agyUriToPath(raw);
    if (!raw || typeof raw !== "string") return "";
    var s = raw.trim();
    if (s.toLowerCase().indexOf("file:///") === 0) {
      try {
        var p = decodeURIComponent(s.slice(7));
        var m = /^\/([a-zA-Z]):(.*)$/.exec(p);
        if (m) return m[1].toLowerCase() + ":" + (m[2] ? m[2].replace(/\//g, "\\") : "\\");
        return p;
      } catch (e) {}
    }
    return s;
  }

  function pathToFileUri(rawPath) {
    var clean = String(rawPath || "").trim();
    if (!clean || clean === "outside-of-project") return "";
    if (clean.toLowerCase().indexOf("file://") === 0) return clean;
    var norm = clean.replace(/\\/g, "/");
    if (/^[a-zA-Z]:\//.test(norm)) {
      return "file:///" + norm;
    }
    if (norm.charAt(0) === "/") {
      return "file://" + norm;
    }
    return norm;
  }

  function txt(el) {
    return (el && (el.innerText || el.textContent) || "").replace(/\s+/g, " ").trim();
  }

  function rawText(el) {
    return (el && (el.innerText || el.textContent) || "").trim();
  }

  function inspectReactFiber() {
    var result = {
      storeState: null,
      sidebarItems: [],
      projects: [],
      agentCustomizations: [],
      rawModelConfigs: [],
      userEmail: ""
    };
    try {
      var root = document.getElementById("root") || document.body;
      if (!root) return result;
      var startFiber = null;
      var rKeys = Object.keys(root);
      for (var i = 0; i < rKeys.length; i++) {
        var k = rKeys[i];
        if (k.indexOf("__reactContainer") === 0 || k.indexOf("__reactFiber") === 0) {
          startFiber = root[k];
          break;
        }
      }
      if (!startFiber && root._reactRootContainer && root._reactRootContainer._internalRoot) {
        startFiber = root._reactRootContainer._internalRoot.current;
      }
      var queue = startFiber ? [startFiber] : [];
      var visited = 0;
      var storeRef = window.__agyStoreRef && typeof window.__agyStoreRef.getState === "function" ? window.__agyStoreRef : null;

      function inspectStoreCandidate(cand) {
        if (!storeRef && cand && typeof cand.getState === "function" && typeof cand.dispatch === "function") {
          storeRef = cand;
          window.__agyStoreRef = cand;
        }
      }

      while (queue.length > 0 && visited < 5500) {
        var node = queue.shift();
        if (!node) continue;
        visited++;

        var props = node.memoizedProps;
        if (props && typeof props === "object") {
          inspectStoreCandidate(props.store);
          if (props.value && typeof props.value === "object") {
            inspectStoreCandidate(props.value.store);
          }
          if (props.variant === "sidebar" && Array.isArray(props.items) && props.items.length > result.sidebarItems.length) {
            result.sidebarItems = props.items;
          }
          if (Array.isArray(props.agentCustomizations) && props.agentCustomizations.length > result.agentCustomizations.length) {
            result.agentCustomizations = props.agentCustomizations;
          }
          var pArr = props.projects || props.workspaces || props.workspaceFolders;
          if (Array.isArray(pArr) && pArr.length > result.projects.length) {
            result.projects = pArr;
          }
        }

        if (node.stateNode && node.stateNode.store) {
          inspectStoreCandidate(node.stateNode.store);
        }

        var dep = node.dependencies && node.dependencies.firstContext;
        var depGuards = 0;
        while (dep && depGuards < 20) {
          depGuards++;
          if (dep.memoizedValue && typeof dep.memoizedValue === "object") {
            inspectStoreCandidate(dep.memoizedValue.store);
            inspectStoreCandidate(dep.memoizedValue);
          }
          dep = dep.next;
        }

        var hook = node.memoizedState;
        var hGuard = 0;
        while (hook && hGuard < 24) {
          hGuard++;
          if (hook.memoizedState && typeof hook.memoizedState === "object") {
            inspectStoreCandidate(hook.memoizedState);
            inspectStoreCandidate(hook.memoizedState.store);
          }
          hook = hook.next;
        }

        if (node.child) queue.push(node.child);
        if (node.sibling) queue.push(node.sibling);
      }

      if (storeRef) {
        try {
          var st = storeRef.getState();
          result.storeState = st;
          if (st && st.userStatus) {
            result.userEmail = st.userStatus.email || "";
            if (st.userStatus.cascadeModelConfigData && Array.isArray(st.userStatus.cascadeModelConfigData.clientModelConfigs)) {
              result.rawModelConfigs = st.userStatus.cascadeModelConfigData.clientModelConfigs;
            }
          }
        } catch (e) {}
      }
    } catch (e) {}
    return result;
  }

  function extractAgents(fiberInfo) {
    var out = [];
    var seen = {};
    var arr = fiberInfo && Array.isArray(fiberInfo.agentCustomizations) ? fiberInfo.agentCustomizations : [];
    for (var i = 0; i < arr.length; i++) {
      var item = arr[i];
      var ag = (item && item.agent) || item;
      if (!ag || ag.disabled) continue;
      var name = String(ag.name || ag.displayName || item.name || "").trim();
      var id = String(ag.id || ag.fileName || name).trim();
      if (!name || seen[id]) continue;
      seen[id] = true;
      var scopeRaw = String(ag.scope || item.scope || "").toLowerCase();
      var scopeZh = scopeRaw.indexOf("global") >= 0 || scopeRaw.indexOf("user") >= 0 ? "全局" : "工作区";
      out.push({
        id: id,
        name: name,
        scope: scopeZh,
        description: String(ag.description || "").trim()
      });
    }
    return out;
  }

  function extractProjectsAndConversations(fiberInfo) {
    var projects = [];
    var seenProj = {};
    var convMap = {};
    var convOrder = [];

    function addProject(name, path, branches) {
      var cleanPath = uriToPath(String(path || "").trim());
      var cleanName = String(name || "").trim();
      if (!cleanName && cleanPath) {
        var parts = cleanPath.replace(/\\/g, "/").replace(/\/+$/, "").split("/");
        cleanName = parts[parts.length - 1] || cleanPath;
      }
      if (!cleanName && !cleanPath) return;
      if (cleanName === "outside-of-project" || cleanPath === "outside-of-project") return;
      var key = (cleanPath || cleanName).toLowerCase();
      var existing = seenProj[key];
      if (!existing && !cleanPath) {
        for (var pk = 0; pk < projects.length; pk++) {
          if (projects[pk].name && projects[pk].name.toLowerCase() === cleanName.toLowerCase()) {
            existing = projects[pk];
            break;
          }
        }
      } else if (!existing && cleanPath && seenProj[cleanName.toLowerCase()]) {
        existing = seenProj[cleanName.toLowerCase()];
        delete seenProj[cleanName.toLowerCase()];
        seenProj[key] = existing;
      }
      if (existing) {
        if (!existing.path && cleanPath) {
          existing.path = cleanPath;
          existing.id = cleanPath;
        }
        if (!existing.name && cleanName) existing.name = cleanName;
        if (Array.isArray(branches)) {
          for (var b = 0; b < branches.length; b++) {
            var br = String(branches[b] || "").trim();
            if (br && existing.branches.indexOf(br) < 0) existing.branches.push(br);
          }
        }
        return;
      }
      var brList = [];
      if (Array.isArray(branches)) {
        for (var j = 0; j < branches.length; j++) {
          var s = String(branches[j] || "").trim();
          if (s && brList.indexOf(s) < 0) brList.push(s);
        }
      }
      var projObj = {
        id: cleanPath || cleanName,
        name: cleanName,
        path: cleanPath,
        branches: brList.length ? brList : ["main"]
      };
      seenProj[key] = projObj;
      projects.push(projObj);
    }

    function upsertConv(raw) {
      if (!raw || !raw.title) return;
      var id = String(raw.id || "").trim();
      var href = String(raw.href || (id ? "/c/" + id : "")).trim();
      if (!id && href.indexOf("/c/") === 0) id = href.slice(3).split("?")[0];
      if (!id && !href) return;
      var cleanPath = uriToPath(String(raw.projectPath || "").trim());
      if (cleanPath === "outside-of-project") cleanPath = "";
      var cleanPName = String(raw.projectName || "").trim();
      if (cleanPName === "outside-of-project" || cleanPName === "Not in Project" || cleanPName === "独立对话") cleanPName = "";
      if (!cleanPName && cleanPath) {
        var segs = cleanPath.replace(/\\/g, "/").replace(/\/+$/, "").split("/");
        cleanPName = segs[segs.length - 1] || cleanPath;
      }
      var cleanBr = String(raw.branch || "").trim();
      if (cleanPName || cleanPath) {
        addProject(cleanPName, cleanPath, cleanBr ? [cleanBr] : []);
      }

      var curPath = window.location.pathname || "/";
      var isActive = Boolean(raw.active || (id && curPath === ("/c/" + id)) || (href && (curPath + window.location.search) === href));
      var prev = convMap[id || href];
      if (!prev) {
        var obj = {
          id: id || href,
          title: String(raw.title).slice(0, 80),
          href: href || ("/c/" + id),
          projectName: cleanPName,
          projectPath: cleanPath,
          branch: cleanBr,
          updatedTime: String(raw.updatedTime || "").trim(),
          active: isActive,
          unread: Boolean(raw.unread),
          pinned: Boolean(raw.pinned),
          archived: Boolean(raw.archived),
          blockerKind: String(raw.blockerKind || "")
        };
        convMap[id || href] = obj;
        convOrder.push(obj);
      } else {
        if (cleanPath && !prev.projectPath) prev.projectPath = cleanPath;
        if (cleanPName && !prev.projectName) prev.projectName = cleanPName;
        if (cleanBr && !prev.branch) prev.branch = cleanBr;
        if (raw.updatedTime && !prev.updatedTime) prev.updatedTime = String(raw.updatedTime).trim();
        if (isActive) prev.active = true;
        if (raw.unread) prev.unread = true;
        if (raw.pinned) prev.pinned = true;
        if (raw.archived) prev.archived = true;
        if (raw.title && (prev.title.indexOf("会话 ") === 0 || raw.preferTitle)) {
          prev.title = String(raw.title).slice(0, 80);
        }
      }
    }

    // Source 1: Document-start WebSocket / ConnectRPC cache
    var cache = window.__agyRpcCache;
    if (cache) {
      var pKeys = Object.keys(cache.projects || {});
      for (var i = 0; i < pKeys.length; i++) {
        var cp = cache.projects[pKeys[i]];
        if (cp) addProject(cp.name, cp.path, cp.branches);
      }
      var cKeys = Object.keys(cache.conversations || {});
      for (var j = 0; j < cKeys.length; j++) {
        var cc = cache.conversations[cKeys[j]];
        if (cc && !cc.archived) upsertConv(cc);
      }
    }

    // Source 2: React 18 Fiber sidebarItems + storeState + project lists
    if (fiberInfo) {
      var fpList = fiberInfo.projects || [];
      for (var fp = 0; fp < fpList.length; fp++) {
        var pItem = fpList[fp];
        if (!pItem) continue;
        var pObj = pItem.project || pItem;
        addProject(pObj.name || pObj.label || "", pObj.fsPath || pObj.path || pObj.uri || "", pObj.branches || []);
      }

      // Parse full un-virtualized flat items from sidebar component
      var sItems = fiberInfo.sidebarItems || [];
      var curGroupName = "";
      var curGroupPath = "";
      for (var si = 0; si < sItems.length; si++) {
        var row = sItems[si];
        if (!row || typeof row !== "object") continue;
        var rType = String(row.type || row.kind || "").toLowerCase();
        if (rType === "header" || rType === "section" || rType === "project" || row.project || row.workspace) {
          var rp = row.project || row.workspace || row;
          var rPath = uriToPath(rp.fsPath || rp.path || rp.uri || row.workspaceUri || row.projectUri || "");
          var rName = String(rp.name || row.label || row.title || "").trim();
          var lowN = rName.toLowerCase();
          if (lowN === "not in project" || lowN === "conversations" || lowN === "outside-of-project" || lowN === "new conversation") {
            curGroupName = "";
            curGroupPath = "";
          } else if (rName || rPath) {
            curGroupName = rName;
            curGroupPath = rPath;
            addProject(rName, rPath, rp.branches || row.branches || []);
          }
        }
        var rowCid = row.cascadeId || row.conversationId || (row.conversation && row.conversation.cascadeId) || (row.id && row.type !== "header" && row.type !== "spacer" ? row.id : "");
        if (rowCid && typeof rowCid === "string" && row.type !== "header" && row.type !== "spacer") {
          var rowTitle = String(row.title || row.label || (row.conversation && (row.conversation.summary || row.conversation.title)) || "").trim();
          var rowPath = uriToPath(row.projectPath || row.workspaceUri || row.workspacePath || (row.project && (row.project.fsPath || row.project.path || row.project.uri)) || curGroupPath || "");
          var rowPName = String(row.projectName || (row.project && row.project.name) || curGroupName || "").trim();
          if (rowTitle && rowTitle !== "New Conversation") {
            upsertConv({
              id: rowCid,
              title: rowTitle,
              href: "/c/" + rowCid,
              projectName: rowPName,
              projectPath: rowPath,
              branch: row.branch || row.branchName || "",
              updatedTime: row.updatedTime || row.subtitle || row.relativeTime || "",
              unread: Boolean(row.isUnread || row.unread),
              pinned: Boolean(row.isPinned || row.pinned),
              preferTitle: true
            });
          }
        }
      }

      // Inspect Redux store slices defensively
      try {
        var st = fiberInfo.storeState;
        if (st && typeof st === "object") {
          var wsArr = st.projects || st.workspaces || st.workspaceFolders || [];
          if (Array.isArray(wsArr)) {
            for (var w = 0; w < wsArr.length; w++) {
              var wi = wsArr[w];
              if (!wi) continue;
              var wp = wi.project || wi;
              addProject(wp.name || wp.label || "", wp.fsPath || wp.path || wp.uri || "", wp.branches || []);
            }
          }
        }
      } catch (e) {}
    }

    // Source 3: Mounted Desktop Sidebar DOM Scraper (works when window.innerWidth == 1080)
    var sidebarRoot = document.querySelector("div[role=\"navigation\"][aria-label=\"Sidebar\"], div[role=\"navigation\"].bg-sidebar, [data-sidebar-scroll-container=\"true\"]") || document;

    // Collect project headers & mark New-Conversation buttons so startNewConversation can click natively
    var projNewBtns = sidebarRoot.querySelectorAll("button[aria-label*=\"New Conversation in Project\"], button[title*=\"New Conversation in Project\"], button[aria-label*=\"New Conversation in Workspace\"]");
    for (var pb = 0; pb < projNewBtns.length; pb++) {
      var btn = projNewBtns[pb];
      var hdrWrap = btn.closest("[class*=\"header\"], div.relative, li, div");
      var hdrName = "";
      if (hdrWrap) {
        var spans = hdrWrap.querySelectorAll("span, div");
        for (var sp = 0; sp < spans.length; sp++) {
          if (spans[sp].contains(btn)) continue;
          var stTxt = txt(spans[sp]);
          if (stTxt && stTxt.length <= 64 && !/^\d+$/.test(stTxt)) {
            hdrName = stTxt;
            break;
          }
        }
      }
      if (hdrName) {
        addProject(hdrName, "", []);
        btn.setAttribute("data-agy-proj-new", hdrName.toLowerCase());
        if (hdrWrap) hdrWrap.setAttribute("data-agy-hdr-proj", hdrName);
      }
    }

    // Walk headers + conversation rows in document order so rows inherit nearest preceding DOM section header
    var orderedEls = sidebarRoot.querySelectorAll("[data-agy-hdr-proj], [data-testid^=\"conversation-row-\"], a[href^=\"/c/\"], a[href*=\"conversation\"], a[href*=\"cascade\"], a[href*=\"?project=\"]");
    var curDomProj = "";
    for (var d = 0; d < orderedEls.length; d++) {
      var el = orderedEls[d];
      if (el.hasAttribute("data-agy-hdr-proj")) {
        curDomProj = el.getAttribute("data-agy-hdr-proj") || "";
        continue;
      }
      if (el.closest("[data-testid=\"conversation-view\"]")) continue;
      var testId = el.getAttribute("data-testid") || "";
      var link = el.tagName === "A" ? el : el.querySelector("a[href]");
      var href = (link && link.getAttribute("href")) || el.getAttribute("data-href") || "";
      var cid = "";
      if (testId.indexOf("conversation-row-") === 0) {
        cid = testId.slice("conversation-row-".length).trim();
        if (!href && cid) href = "/c/" + cid;
      } else if (href.indexOf("/c/") === 0) {
        cid = href.slice(3).split("?")[0];
      }
      if (!cid && (!href || href === "#" || href.indexOf("/__agy") === 0)) continue;
      if (!cid && href.indexOf("/c/") !== 0 && href.indexOf("conversation") < 0 && href.indexOf("cascade") < 0 && href.indexOf("project=") < 0) continue;

      // Extract clean row title excluding trailing time & action kebab text
      var clone = (link || el).cloneNode(true);
      var killSelectors = clone.querySelectorAll(".agy-row-actions, [data-testid=\"conversation-kebab\"], button");
      for (var ks = 0; ks < killSelectors.length; ks++) {
        if (killSelectors[ks].parentNode) killSelectors[ks].parentNode.removeChild(killSelectors[ks]);
      }
      var titleText = txt(clone).slice(0, 80);
      if (!titleText || titleText === "New Conversation") continue;

      var projParam = "";
      var branchVal = "";
      try {
        var u = new URL(href, window.location.origin);
        projParam = u.searchParams.get("project") || u.searchParams.get("ws") || "";
        branchVal = u.searchParams.get("branch") || "";
      } catch (e) {}

      var unread = !!el.querySelector("[data-testid*=\"unread\"], .bg-blue-500, .bg-primary");
      upsertConv({
        id: cid || href,
        title: titleText,
        href: href || ("/c/" + cid),
        projectName: curDomProj,
        projectPath: (projParam && projParam !== "outside-of-project") ? projParam : "",
        branch: branchVal,
        unread: unread,
        preferTitle: true
      });
    }

    return { projects: projects, conversations: convOrder };
  }

  function extractInlineMarkdown(node) {
    if (!node) return "";
    if (node.nodeType === 3) return node.nodeValue || "";
    if (node.nodeType !== 1) return "";
    var tag = (node.tagName || "").toUpperCase();
    if (tag === "BR") return "\n";
    if (tag === "CODE" && !node.closest("pre")) {
      var codeTxt = (node.textContent || "").trim();
      return codeTxt ? ("`" + codeTxt + "`") : "";
    }
    if (tag === "STRONG" || tag === "B") {
      var bTxt = innerInline(node).trim();
      return bTxt ? ("**" + bTxt + "**") : "";
    }
    if (tag === "BUTTON") return "";
    return innerInline(node);
  }

  function innerInline(el) {
    var s = "";
    var children = el.childNodes || [];
    for (var i = 0; i < children.length; i++) {
      s += extractInlineMarkdown(children[i]);
    }
    return s;
  }

  function translateStepTitle(raw) {
    var s = String(raw || "").replace(/\s+/g, " ").trim();
    if (!s) return "";
    if (/^thought\b/i.test(s) || /^thinking/i.test(s)) return "思考过程 · " + s.replace(/^thought\s*(for)?\s*/i, "");
    if (/^worked\s+for/i.test(s)) return "执行耗时 · " + s.replace(/^worked\s+for\s*/i, "");
    if (/^(view|read|analyzed|reading)\b/i.test(s)) return "读取文件 · " + s.replace(/^(viewed|view|read|analyzed|reading)\s*/i, "");
    if (/^(edit|edited|wrote|modified|updated|replace)/i.test(s)) return "修改文件 · " + s.replace(/^(edited|edit|wrote|modified|updated|replaced)\s*/i, "");
    if (/^(ran|running|run|executed)\b/i.test(s)) return "执行命令 · " + s.replace(/^(ran|running|run|executed)\s*/i, "");
    if (/^(searched|grep|find|searching)\b/i.test(s)) return "检索代码 · " + s.replace(/^(searched|grep|find|searching)\s*/i, "");
    return s;
  }

  function parseAssistantContainer(el, startArtIdx) {
    var steps = [];
    var blocks = [];
    var turnArtifacts = [];
    var seenStep = {};

    // Collect step/tool/thinking summary chips/buttons first
    var stepNodes = el.querySelectorAll("details, [data-testid*=\"step\"], [data-testid*=\"thought\"], [data-testid*=\"tool\"], summary, button");
    for (var s = 0; s < stepNodes.length; s++) {
      var sn = stepNodes[s];
      if (sn.closest(".user-input-buttons-container") || sn.closest("[data-testid=\"user-input-step\"]") || sn.closest("pre")) continue;
      var stRaw = txt(sn);
      if (!stRaw || stRaw.length > 140) continue;
      if (stRaw.indexOf("Copy") === 0 || stRaw === "复制") continue;

      if (stRaw.indexOf(".md") >= 0 || stRaw.indexOf("Artifact") >= 0 || stRaw.indexOf("Diff") >= 0 || stRaw.indexOf("Plan") >= 0) {
        if (!sn.hasAttribute("data-agy-art-idx")) {
          sn.setAttribute("data-agy-art-idx", String(startArtIdx + turnArtifacts.length));
        }
        var aIdx = Number(sn.getAttribute("data-agy-art-idx"));
        turnArtifacts.push({
          title: stRaw.slice(0, 48),
          kind: stRaw.indexOf("Diff") >= 0 ? "diff" : "artifact",
          index: aIdx
        });
        continue;
      }

      if (/^(thought|thinking|worked\s+for|viewed|read|analyzed|edited|wrote|modified|ran|running|searched|grep|completed|subagent|思考|读取|编辑|执行|检索)/i.test(stRaw) ||
          sn.tagName === "SUMMARY" || (sn.getAttribute("data-testid") || "").indexOf("step") >= 0) {
        var zhTitle = translateStepTitle(stRaw);
        if (zhTitle && !seenStep[zhTitle]) {
          seenStep[zhTitle] = true;
          steps.push({
            kind: "step",
            title: zhTitle.slice(0, 72),
            detail: "",
            snippet: "",
            done: stRaw.toLowerCase().indexOf("running") < 0
          });
        }
      }
    }

    // Collect structured markdown blocks from prose / content containers
    var contentRoots = el.querySelectorAll("[data-turn-content], [data-testid=\"turn-content\"], .markdown, .prose");
    var roots = contentRoots.length > 0 ? Array.prototype.slice.call(contentRoots) : [el];

    function walkBlocks(node) {
      if (!node || node.nodeType !== 1) return;
      if (node.closest && (node.closest(".user-input-buttons-container") || node.closest("details") || node.closest("[data-testid*=\"thought\"]"))) return;
      var tag = (node.tagName || "").toUpperCase();
      if (tag === "BUTTON" || tag === "SVG") return;

      if (tag === "PRE") {
        var codeEl = node.querySelector("code") || node;
        var lang = "";
        var cls = (codeEl.className || "") + " " + (node.className || "");
        var lm = cls.match(/language-([a-zA-Z0-9_+-]+)/);
        if (lm) lang = lm[1];
        var rawCode = (codeEl.textContent || "").replace(/\s+Copy\s*$/, "").trimEnd();
        if (rawCode) {
          blocks.push({ type: "code", text: rawCode, lang: lang, level: 0, ordered: false, items: [] });
        }
        return;
      }

      if (/^H[1-6]$/.test(tag)) {
        var ht = txt(node);
        if (ht) {
          blocks.push({ type: "heading", text: ht, lang: "", level: Number(tag.slice(1)), ordered: false, items: [] });
        }
        return;
      }

      if (tag === "UL" || tag === "OL") {
        var listItems = [];
        var lis = node.children || [];
        for (var li = 0; li < lis.length; li++) {
          if (lis[li].tagName && lis[li].tagName.toUpperCase() === "LI") {
            var lt = innerInline(lis[li]).replace(/\s+/g, " ").trim();
            if (lt) listItems.push(lt);
          }
        }
        if (listItems.length > 0) {
          blocks.push({ type: "list", text: listItems.join("\n"), lang: "", level: 0, ordered: tag === "OL", items: listItems });
        }
        return;
      }

      if (tag === "BLOCKQUOTE") {
        var qt = txt(node);
        if (qt) blocks.push({ type: "quote", text: qt, lang: "", level: 0, ordered: false, items: [] });
        return;
      }

      if (tag === "P") {
        var pt = innerInline(node).replace(/[ \t]+/g, " ").trim();
        if (pt) blocks.push({ type: "paragraph", text: pt, lang: "", level: 0, ordered: false, items: [] });
        return;
      }

      // Container div: check if it only holds inline/text or sub-blocks
      var hasBlockChild = false;
      var ch = node.children || [];
      for (var c = 0; c < ch.length; c++) {
        var ct = (ch[c].tagName || "").toUpperCase();
        if (ct === "P" || ct === "PRE" || ct === "UL" || ct === "OL" || ct === "BLOCKQUOTE" || /^H[1-6]$/.test(ct) || ct === "DIV") {
          hasBlockChild = true;
          break;
        }
      }
      if (hasBlockChild) {
        for (var c2 = 0; c2 < ch.length; c2++) {
          walkBlocks(ch[c2]);
        }
      } else {
        var leafText = innerInline(node).replace(/[ \t]+/g, " ").trim();
        if (leafText && !seenStep[translateStepTitle(leafText)]) {
          blocks.push({ type: "paragraph", text: leafText, lang: "", level: 0, ordered: false, items: [] });
        }
      }
    }

    for (var r = 0; r < roots.length; r++) {
      walkBlocks(roots[r]);
    }

    var fullParts = [];
    for (var b = 0; b < blocks.length; b++) {
      fullParts.push(blocks[b].text);
    }
    var plainText = fullParts.join("\n\n").trim();
    if (!plainText) {
      plainText = rawText(el);
      if (plainText && blocks.length === 0) {
        blocks.push({ type: "paragraph", text: plainText, lang: "", level: 0, ordered: false, items: [] });
      }
    }

    return { steps: steps, blocks: blocks, text: plainText, artifacts: turnArtifacts };
  }

  function parseUserTurnElement(uEl, userTurnIndex) {
    var clone = uEl.cloneNode(true);
    var removeNodes = clone.querySelectorAll(".user-input-buttons-container, [data-testid=\"user-message-actions\"], [data-testid=\"queued-decorators\"], button");
    for (var i = 0; i < removeNodes.length; i++) {
      if (removeNodes[i].parentNode) removeNodes[i].parentNode.removeChild(removeNodes[i]);
    }
    var chips = [];
    var chipEls = uEl.querySelectorAll("[data-lexical-decorator=\"true\"], [data-testid*=\"chip\"]");
    for (var c = 0; c < chipEls.length; c++) {
      var ct = txt(chipEls[c]);
      if (ct && chips.indexOf(ct) < 0) chips.push(ct);
    }
    var msgText = (clone.innerText || clone.textContent || "").trim();
    return {
      id: "user-" + userTurnIndex,
      role: "user",
      text: msgText,
      time: "",
      chips: chips,
      queued: !!uEl.querySelector("[data-testid=\"queued-decorators\"]"),
      steps: [],
      blocks: [],
      artifacts: [],
      userTurnIndex: userTurnIndex
    };
  }

  function extractConversationTurns(cascadeId, isStreaming) {
    var view = document.querySelector("[data-testid=\"conversation-view\"]");
    var hasOlderMessages = false;
    var isConversationLoading = false;
    var turns = [];

    if (view) {
      var viewport = view.querySelector("[data-testid=\"autoscroll-viewport\"]") ||
        view.querySelector("div.overflow-y-auto");
      if (viewport && isStreaming) {
        try {
          var dist = viewport.scrollHeight - viewport.clientHeight - viewport.scrollTop;
          if (dist < 480) {
            viewport.scrollTop = viewport.scrollHeight;
          }
        } catch (e) {}
      }

      var olderBtns = view.querySelectorAll("button");
      for (var ob = 0; ob < olderBtns.length; ob++) {
        var obt = txt(olderBtns[ob]).toLowerCase();
        if (obt.indexOf("load older") >= 0 || obt.indexOf("older messages") >= 0) {
          hasOlderMessages = true;
          olderBtns[ob].setAttribute("data-agy-older-btn", "1");
          break;
        }
      }

      var listRoot = (viewport && viewport.querySelector(".mx-auto.w-full")) || viewport || view;
      for (var uw = 0; uw < 4 && listRoot && listRoot.children; uw++) {
        if (listRoot.children.length === 1) {
          var only = listRoot.children[0];
          var hasDirectUserChild = false;
          var och = only.children || [];
          for (var oi = 0; oi < och.length; oi++) {
            if (och[oi].matches && (och[oi].matches("[data-testid=\"user-input-step\"]") || och[oi].matches(".group\\/user-input-step"))) {
              hasDirectUserChild = true;
              break;
            }
          }
          if (only.tagName === "DIV" &&
              !hasDirectUserChild &&
              !(only.matches && (only.matches("[data-testid=\"user-input-step\"]") || only.matches(".group\\/user-input-step")))) {
            listRoot = only;
            continue;
          }
        } else if (listRoot.children.length === 2) {
          var c0Older = (listRoot.children[0].hasAttribute && listRoot.children[0].hasAttribute("data-agy-older-btn")) ||
            (listRoot.children[0].querySelector && !!listRoot.children[0].querySelector("[data-agy-older-btn]"));
          if (c0Older && listRoot.children[1].tagName === "DIV" && listRoot.children[1].children && listRoot.children[1].children.length >= 1) {
            listRoot = listRoot.children[1];
            continue;
          }
        }
        break;
      }
      var uIdx = 0;
      var artIdx = 0;
      var childNodes = listRoot ? listRoot.children : [];

      if (childNodes && childNodes.length > 0) {
        var pendingAssistantParts = [];
        function flushAssistantParts() {
          if (pendingAssistantParts.length === 0) return;
          var aggSteps = [];
          var aggBlocks = [];
          var aggArts = [];
          var textParts = [];
          for (var p = 0; p < pendingAssistantParts.length; p++) {
            var parsed = parseAssistantContainer(pendingAssistantParts[p], artIdx + aggArts.length);
            for (var s = 0; s < parsed.steps.length; s++) aggSteps.push(parsed.steps[s]);
            for (var b = 0; b < parsed.blocks.length; b++) aggBlocks.push(parsed.blocks[b]);
            for (var a = 0; a < parsed.artifacts.length; a++) aggArts.push(parsed.artifacts[a]);
            if (parsed.text) textParts.push(parsed.text);
          }
          artIdx += aggArts.length;
          pendingAssistantParts = [];
          if (aggBlocks.length > 0 || aggSteps.length > 0 || textParts.length > 0) {
            turns.push({
              id: "ai-" + turns.length,
              role: "assistant",
              text: textParts.join("\n\n").trim(),
              time: "",
              chips: [],
              queued: false,
              steps: aggSteps,
              blocks: aggBlocks,
              artifacts: aggArts,
              userTurnIndex: -1
            });
          }
        }

        for (var ch = 0; ch < childNodes.length; ch++) {
          var itemEl = childNodes[ch];
          if (!itemEl || itemEl.closest("[data-testid=\"agent-input-box\"]")) continue;
          if (itemEl.matches && (itemEl.matches(".user-input-buttons-container") || itemEl.matches("[data-testid=\"user-message-actions\"]"))) continue;
          if (itemEl.closest && (itemEl.closest(".user-input-buttons-container") || itemEl.closest("[data-testid=\"user-message-actions\"]"))) continue;
          if (itemEl.querySelector && itemEl.querySelector("[data-agy-older-btn]")) continue;
          if (itemEl.hasAttribute && itemEl.hasAttribute("data-agy-older-btn")) continue;

          var isUserSelf = itemEl.matches && (itemEl.matches("[data-testid=\"user-input-step\"]") || itemEl.matches(".group\\/user-input-step"));
          var nestedUsers = itemEl.querySelectorAll ? itemEl.querySelectorAll("[data-testid=\"user-input-step\"], .group\\/user-input-step") : [];
          if (isUserSelf || nestedUsers.length === 1) {
            flushAssistantParts();
            var targetUser = isUserSelf ? itemEl : nestedUsers[0];
            targetUser.setAttribute("data-agy-user-idx", String(uIdx));
            turns.push(parseUserTurnElement(targetUser, uIdx));
            uIdx++;
          } else if (nestedUsers.length > 1) {
            for (var nu = 0; nu < nestedUsers.length; nu++) {
              flushAssistantParts();
              nestedUsers[nu].setAttribute("data-agy-user-idx", String(uIdx));
              turns.push(parseUserTurnElement(nestedUsers[nu], uIdx));
              uIdx++;
            }
          } else {
            var itemTxt = txt(itemEl);
            if (itemTxt || (itemEl.querySelector && itemEl.querySelector("pre, code, details, [data-turn-content]"))) {
              pendingAssistantParts.push(itemEl);
            }
          }
        }
        flushAssistantParts();
      }

      if (turns.length === 0) {
        var spinner = view.querySelector(".animate-spin, [name=\"progress_activity\"]");
        if (spinner) isConversationLoading = true;
      }
    }

    if (turns.length === 0 && cascadeId && window.__agyRpcCache && window.__agyRpcCache.trajectories[cascadeId]) {
      turns = window.__agyRpcCache.trajectories[cascadeId];
      if (turns.length > 0) isConversationLoading = false;
    }

    return {
      turns: turns,
      isConversationLoading: isConversationLoading,
      hasOlderMessages: hasOlderMessages
    };
  }
        """.trimIndent()

        internal val INSTALL_SCRIPT_B: String = """
  function visibleButtons(root) {
    var out = [];
    var all = (root || document).querySelectorAll("button, [role=\"button\"]");
    for (var i = 0; i < all.length; i++) {
      var b = all[i];
      if (!b || b.disabled) continue;
      if (b.closest("[data-testid=\"agent-input-box\"]")) continue;
      if (b.closest("div[role=\"navigation\"][aria-label=\"Sidebar\"], div[role=\"navigation\"].bg-sidebar")) continue;
      var t = txt(b);
      if (t) out.push({ el: b, text: t });
    }
    return out;
  }

  function detectBlocker() {
    var writeIn = document.querySelector("[data-testid=\"ask-question-writein\"]");
    var radios = document.querySelectorAll("input[type=\"radio\"], input[type=\"checkbox\"], input[name^=\"ask-question-\"]");
    var askHdr = document.querySelector("[data-testid=\"ask-question-header-text\"]");
    if (writeIn || radios.length > 0 || askHdr) {
      var container = (writeIn && writeIn.closest("form, [role=\"dialog\"], .rounded-xl, .rounded-2xl, div")) ||
        (askHdr && askHdr.closest("[role=\"dialog\"], .rounded-xl, .rounded-2xl, div")) ||
        (radios[0] && radios[0].closest("form, [role=\"dialog\"], .rounded-xl, .rounded-2xl, div")) || document.body;
      var opts = [];
      var isMulti = false;
      var inputs = container.querySelectorAll("input[type=\"radio\"], input[type=\"checkbox\"]");
      for (var i = 0; i < inputs.length; i++) {
        var inp = inputs[i];
        if (inp.value === "__write_in__" || inp.getAttribute("data-testid") === "ask-question-writein") continue;
        if (inp.type === "checkbox") isMulti = true;
        var lblEl = inp.closest("label") || inp.parentElement;
        var label = txt(lblEl);
        if (label) opts.push({ label: label, checked: !!inp.checked });
      }
      var qTitle = (askHdr && txt(askHdr)) || txt(container.querySelector("h1, h2, h3, h4, p, [role=\"heading\"]")) || "请确认下方选项或补充说明";
      if (opts.length > 0 || writeIn) {
        return {
          kind: "ask",
          title: qTitle,
          subtitle: isMulti ? "可多选 + 补充说明" : "单选 + 补充说明",
          commandText: "",
          isMultiSelect: isMulti,
          options: opts,
          buttons: ["提交回答"]
        };
      }
    }

    var signInBanner = document.querySelector("[data-testid=\"mobile-signin-banner\"], [href*=\"/__agy/signin\"]");
    if (signInBanner && signInBanner.offsetParent !== null) {
      return {
        kind: "oauth",
        title: "桌面端账号需要远程授权",
        subtitle: "完成网页登录后贴回回调链接即可",
        commandText: "",
        isMultiSelect: false,
        options: [],
        buttons: ["打开授权页", "提交完成授权"]
      };
    }

    var permModal = document.querySelector("[data-testid=\"declared-permissions-modal\"]");
    if (permModal) {
      return {
        kind: "cmd",
        title: "权限与命令待确认",
        subtitle: txt(permModal).slice(0, 120),
        commandText: txt(permModal).slice(0, 220),
        isMultiSelect: false,
        options: [],
        buttons: ["Allow", "Reject"]
      };
    }

    var convoView = document.querySelector("[data-testid=\"conversation-view\"]") || document.body;
    var btns = visibleButtons(convoView);
    var hasReject = false;
    var allowBtn = null;
    var proceedBtn = null;
    var cmdButtons = [];
    for (var j = 0; j < btns.length; j++) {
      var low = btns[j].text.toLowerCase();
      if (low === "reject" || low === "deny" || low === "拒绝" || low === "cancel") {
        hasReject = true;
        cmdButtons.push(btns[j].text);
      } else if (low === "run" || low === "allow" || low === "accept" || low.indexOf("always allow") >= 0 || low.indexOf("允许") >= 0) {
        allowBtn = btns[j];
        cmdButtons.push(btns[j].text);
      } else if (low === "proceed" || low.indexOf("approve") >= 0 || low.indexOf("确认执行") >= 0 || low.indexOf("确认计划") >= 0) {
        proceedBtn = btns[j];
      }
    }

    if (allowBtn && (hasReject || allowBtn.el.closest("pre, [class*=\"terminal\"], [class*=\"command\"], [role=\"dialog\"]"))) {
      var card = allowBtn.el.closest("[role=\"dialog\"], .rounded-xl, .rounded-2xl, [class*=\"card\"]") || allowBtn.el.parentElement.parentElement;
      var codeEl = card && card.querySelector("pre, code");
      return {
        kind: "cmd",
        title: "终端命令待授权",
        subtitle: txt(card).slice(0, 80),
        commandText: txt(codeEl) || txt(card).slice(0, 160),
        isMultiSelect: false,
        options: [],
        buttons: cmdButtons
      };
    }

    if (proceedBtn) {
      var pCard = proceedBtn.el.closest("[role=\"dialog\"], .rounded-xl, .rounded-2xl") || proceedBtn.el.parentElement;
      return {
        kind: "plan",
        title: "实施计划待确认",
        subtitle: txt(pCard).slice(0, 140),
        commandText: "",
        isMultiSelect: false,
        options: [],
        buttons: [proceedBtn.text]
      };
    }

    return null;
  }

  function extractComposerMeta() {
    var box = document.querySelector("[data-testid=\"agent-input-box\"]");
    var modelLabel = "";
    var effort = "";
    var policy = "Auto";
    var agent = "";
    if (!box) {
      return { model: modelLabel, effort: effort, policy: policy, agent: agent };
    }
    var btns = box.querySelectorAll("button");
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      var tid = (b.getAttribute("data-testid") || "").toLowerCase();
      var aria = (b.getAttribute("aria-label") || "").toLowerCase();
      var t = txt(b);
      if (!t && !tid && !aria) continue;
      if (tid.indexOf("model") >= 0 || aria.indexOf("model") >= 0 ||
          t.indexOf("Gemini") >= 0 || t.indexOf("Claude") >= 0 || t.indexOf("GPT") >= 0 ||
          t.indexOf("o3") >= 0 || t.indexOf("o4") >= 0) {
        var mMatch = t.match(/^(.*?)\s*\((Low|Medium|High|Minimal|Thinking|Fast|Deep)\)\s*$/i);
        if (mMatch) {
          modelLabel = mMatch[1].trim();
          effort = mMatch[2].trim();
        } else {
          var eMatch = t.match(/^(.*?)\s+(Low|Medium|High)$/i);
          if (eMatch) {
            modelLabel = eMatch[1].trim();
            effort = eMatch[2].trim();
          } else {
            modelLabel = t;
          }
        }
      } else if (tid.indexOf("agent") >= 0 || tid.indexOf("script") >= 0) {
        if (t && t !== "@") agent = t.replace(/^@/, "");
      } else if (t === "Auto" || t === "Confirm" || t === "Turbo" ||
          t.indexOf("Ask every") >= 0 || t.indexOf("Always") >= 0 ||
          tid.indexOf("policy") >= 0 || aria.indexOf("policy") >= 0) {
        var tl = t.toLowerCase();
        if (tl.indexOf("turbo") >= 0 || tl.indexOf("always") >= 0) policy = "Turbo";
        else if (tl.indexOf("confirm") >= 0 || tl.indexOf("ask") >= 0) policy = "Confirm";
        else policy = "Auto";
      }
    }
    return { model: modelLabel, effort: effort, policy: policy, agent: agent };
  }

  function extractWorkspaceAndBranch() {
    var ws = "";
    var br = "";
    try {
      var sp = new URLSearchParams(window.location.search || "");
      var qWs = sp.get("project") || sp.get("ws") || "";
      if (qWs && qWs !== "outside-of-project") ws = uriToPath(qWs);
      br = sp.get("branch") || "";
    } catch (e) {}
    if (!ws) {
      var bc = document.querySelector("[data-testid=\"workspace-breadcrumb\"], [data-testid=\"project-name\"]");
      if (bc) ws = uriToPath(txt(bc));
    }
    return { workspace: ws, branch: br };
  }

  function extractSubagentsAndTasks() {
    var subagents = [];
    var seenSa = {};
    var cards = document.querySelectorAll("[data-testid*=\"swarm\"], [data-testid*=\"subagent\"]");
    for (var i = 0; i < cards.length; i++) {
      var el = cards[i];
      if (el.closest("[data-testid=\"agent-input-box\"]")) continue;
      var t = txt(el);
      if (!t || t.length > 90) continue;
      if (!seenSa[t]) {
        seenSa[t] = true;
        subagents.push({
          name: t,
          role: "后台协作",
          model: "",
          stateZh: t.toLowerCase().indexOf("complete") >= 0 || t.indexOf("完成") >= 0 ? "已完成" : "运行中"
        });
      }
      if (subagents.length >= 6) break;
    }

    var bgTasks = [];
    var termBtns = document.querySelectorAll("[data-testid*=\"terminal\"], [data-testid*=\"background\"]");
    for (var j = 0; j < termBtns.length; j++) {
      var tt = txt(termBtns[j]);
      if (tt && tt.length <= 64) {
        bgTasks.push({ id: "term-" + j, title: tt, running: true });
      }
      if (bgTasks.length >= 6) break;
    }
    return { subagents: subagents, bgTasks: bgTasks };
  }

  function collectSnapshot() {
    enforceLightTheme();
    try {
      var navEl = document.querySelector("div[role=\"navigation\"][aria-label=\"Sidebar\"], div[role=\"navigation\"].bg-sidebar");
      var navHidden = !navEl || (navEl.getBoundingClientRect && navEl.getBoundingClientRect().width < 40);
      if (navHidden && !window.__agySidebarAutoExpanded) {
        var tog = document.querySelector("[data-testid=\"sidebar-toggle\"]");
        if (tog) {
          window.__agySidebarAutoExpanded = true;
          tog.click();
        }
      }
    } catch (e) {}
    var p = window.location.pathname || "/";
    var cascadeId = "";
    if (p.indexOf("/c/") === 0) {
      cascadeId = p.slice(3).split("/")[0].split("?")[0];
    }

    var editor = document.querySelector("[data-testid=\"agent-input-box\"] [data-lexical-editor=\"true\"]") ||
      document.querySelector("[data-lexical-editor=\"true\"]");
    var inputBox = document.querySelector("[data-testid=\"agent-input-box\"]");
    var streaming = false;
    if (inputBox) {
      var boxBtns = inputBox.querySelectorAll("button");
      for (var i = 0; i < boxBtns.length; i++) {
        var al = (boxBtns[i].getAttribute("aria-label") || txt(boxBtns[i])).toLowerCase();
        if (al.indexOf("stop") >= 0 || al.indexOf("cancel") >= 0 || al.indexOf("停止") >= 0) {
          streaming = true;
          break;
        }
      }
    }

    var title = "";
    var hEl = document.querySelector("[data-testid=\"conversation-title\"], header h1, header h2");
    if (hEl) title = txt(hEl);

    var fiberInfo = inspectReactFiber();
    var rawModelConfigs = fiberInfo.rawModelConfigs || [];
    var userEmail = fiberInfo.userEmail || "";
    if ((!rawModelConfigs || !rawModelConfigs.length) && window.__agyRpcCache && window.__agyRpcCache.userStatus) {
      var us = window.__agyRpcCache.userStatus;
      if (!userEmail) userEmail = us.email || "";
      if (us.cascadeModelConfigData && Array.isArray(us.cascadeModelConfigData.clientModelConfigs)) {
        rawModelConfigs = us.cascadeModelConfigData.clientModelConfigs;
      }
    }

    var tree = extractProjectsAndConversations(fiberInfo);
    if (!title && cascadeId) {
      for (var ci = 0; ci < tree.conversations.length; ci++) {
        if (tree.conversations[ci].id === cascadeId) {
          title = tree.conversations[ci].title;
          break;
        }
      }
    }
    if (!title) title = document.title || "Antigravity 会话";

    var locMeta = extractWorkspaceAndBranch();
    if (!locMeta.workspace && cascadeId) {
      for (var cj = 0; cj < tree.conversations.length; cj++) {
        if (tree.conversations[cj].id === cascadeId) {
          locMeta.workspace = tree.conversations[cj].projectPath || tree.conversations[cj].projectName;
          if (!locMeta.branch) locMeta.branch = tree.conversations[cj].branch;
          break;
        }
      }
    }

    var turnInfo = extractConversationTurns(cascadeId, streaming);
    var composerMeta = extractComposerMeta();
    var auxMeta = extractSubagentsAndTasks();
    var userMsgs = document.querySelectorAll("[data-testid=\"user-input-step\"], .user-input-buttons-container");
    var userMsgCount = userMsgs.length;
    if (userMsgCount === 0 && turnInfo.turns.length > 0) {
      for (var tu = 0; tu < turnInfo.turns.length; tu++) {
        if (turnInfo.turns[tu].role === "user") userMsgCount++;
      }
    }

    var artifacts = [];
    for (var ti = 0; ti < turnInfo.turns.length; ti++) {
      var ta = turnInfo.turns[ti].artifacts || [];
      for (var ai = 0; ai < ta.length; ai++) {
        if (artifacts.length < 12) artifacts.push(ta[ai]);
      }
    }

    return {
      route: p + (window.location.search || ""),
      cascadeId: cascadeId,
      title: title.slice(0, 64),
      workspace: locMeta.workspace,
      branch: locMeta.branch,
      homeDir: (window.__agyRpcCache && window.__agyRpcCache.homeDir) || "",
      streaming: streaming,
      isConversationLoading: turnInfo.isConversationLoading,
      hasOlderMessages: turnInfo.hasOlderMessages,
      composerReady: !!editor,
      activeModel: composerMeta.model,
      activeEffort: composerMeta.effort,
      activePolicy: composerMeta.policy,
      activeAgent: composerMeta.agent,
      userEmail: userEmail,
      userMessageCount: userMsgCount,
      projects: tree.projects,
      conversations: tree.conversations.slice(0, 60),
      rawModelConfigs: rawModelConfigs,
      agents: extractAgents(fiberInfo),
      turns: turnInfo.turns,
      blocker: detectBlocker(),
      artifacts: artifacts,
      subagents: auxMeta.subagents,
      bgTasks: auxMeta.bgTasks
    };
  }

  var emitTimer = 0;
  var lastEmitMs = 0;
  function emitSnapshotNow() {
    emitTimer = 0;
    lastEmitMs = Date.now();
    try {
      var snap = collectSnapshot();
      if (window.AgyNativeBridge && typeof window.AgyNativeBridge.onBridgeState === "function") {
        window.AgyNativeBridge.onBridgeState(JSON.stringify(snap));
      }
    } catch (e) {}
  }

  function scheduleEmit(immediate) {
    if (immediate) {
      if (emitTimer) { clearTimeout(emitTimer); emitTimer = 0; }
      emitSnapshotNow();
      return;
    }
    if (emitTimer) return;
    var elapsed = Date.now() - lastEmitMs;
    var wait = elapsed >= 120 ? 30 : (120 - elapsed);
    emitTimer = setTimeout(emitSnapshotNow, wait);
  }

  function findSubmitButton() {
    var box = document.querySelector("[data-testid=\"agent-input-box\"]");
    if (!box) return null;
    var btns = box.querySelectorAll("button");
    var fallback = null;
    for (var i = btns.length - 1; i >= 0; i--) {
      var b = btns[i];
      if (b.disabled) continue;
      var al = (b.getAttribute("aria-label") || b.getAttribute("data-testid") || txt(b)).toLowerCase();
      if (al.indexOf("send") >= 0 || al.indexOf("submit") >= 0 || al.indexOf("发送") >= 0) return b;
      if (!fallback) fallback = b;
    }
    return fallback;
  }

  function clickMenuAndPick(triggerBtn, matchList, subMatchList) {
    if (!triggerBtn) return false;
    triggerBtn.click();
    setTimeout(function() {
      try {
        var items = document.querySelectorAll("[role=\"menuitem\"], [role=\"option\"], [role=\"menuitemradio\"], [data-radix-collection-item], button");
        var picked = null;
        for (var k = 0; k < matchList.length && !picked; k++) {
          var needle = String(matchList[k] || "").toLowerCase();
          if (!needle) continue;
          for (var j = 0; j < items.length; j++) {
            var it = items[j];
            if (it.closest("[data-testid=\"agent-input-box\"]")) continue;
            var t = txt(it).toLowerCase();
            if (t && t.indexOf(needle) >= 0) {
              picked = it;
              break;
            }
          }
        }
        if (picked) {
          picked.dispatchEvent(new MouseEvent("mouseenter", { bubbles: true }));
          picked.dispatchEvent(new MouseEvent("pointerenter", { bubbles: true }));
          if (subMatchList && subMatchList.length > 0) {
            setTimeout(function() {
              try {
                var subItems = document.querySelectorAll("[role=\"menuitem\"], [role=\"option\"], [role=\"menuitemradio\"], button");
                var subPicked = null;
                for (var s = 0; s < subMatchList.length && !subPicked; s++) {
                  var sn = String(subMatchList[s] || "").toLowerCase();
                  if (!sn) continue;
                  for (var r = 0; r < subItems.length; r++) {
                    var stEl = subItems[r];
                    if (stEl === picked || stEl.closest("[data-testid=\"agent-input-box\"]")) continue;
                    if (txt(stEl).toLowerCase() === sn || txt(stEl).toLowerCase().indexOf(sn) >= 0) {
                      subPicked = stEl;
                      break;
                    }
                  }
                }
                if (subPicked) {
                  subPicked.click();
                } else {
                  picked.click();
                }
              } finally {
                scheduleEmit(false);
              }
            }, 130);
            return;
          }
          picked.click();
        } else {
          document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", bubbles: true }));
        }
      } finally {
        if (!picked || !subMatchList || subMatchList.length === 0) {
          scheduleEmit(false);
        }
      }
    }, 140);
    return true;
  }

  function findModelTriggerBtn() {
    var box = document.querySelector("[data-testid=\"agent-input-box\"]");
    if (!box) return null;
    var btns = box.querySelectorAll("button");
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      var tid = (b.getAttribute("data-testid") || "").toLowerCase();
      var aria = (b.getAttribute("aria-label") || "").toLowerCase();
      var t = txt(b);
      if (tid.indexOf("model") >= 0 || aria.indexOf("model") >= 0 ||
          t.indexOf("Gemini") >= 0 || t.indexOf("Claude") >= 0 || t.indexOf("GPT") >= 0 || t.indexOf("Model") >= 0) {
        return b;
      }
    }
    return null;
  }

  function findPolicyTriggerBtn() {
    var box = document.querySelector("[data-testid=\"agent-input-box\"]");
    if (!box) return null;
    var btns = box.querySelectorAll("button");
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      var tid = (b.getAttribute("data-testid") || "").toLowerCase();
      var aria = (b.getAttribute("aria-label") || "").toLowerCase();
      var t = txt(b);
      if (tid.indexOf("policy") >= 0 || aria.indexOf("policy") >= 0 ||
          t === "Auto" || t === "Confirm" || t === "Turbo" ||
          t.indexOf("Ask every") >= 0 || t.indexOf("Always") >= 0) {
        return b;
      }
    }
    return null;
  }

  function insertTextIntoEditor(editor, text) {
    editor.focus({ preventScroll: true });
    editor.dispatchEvent(new FocusEvent("focusin", { bubbles: true }));
    if (editor.tagName === "TEXTAREA") {
      var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, "value").set;
      setter.call(editor, text);
      editor.dispatchEvent(new Event("input", { bubbles: true }));
      return;
    }

    try {
      var sel = window.getSelection();
      var range = document.createRange();
      range.selectNodeContents(editor);
      if (sel) {
        sel.removeAllRanges();
        sel.addRange(range);
      }
      var dt = typeof DataTransfer === "function" ? new DataTransfer() : null;
      if (dt) dt.setData("text/plain", text);
      var beforeEv = new InputEvent("beforeinput", {
        bubbles: true,
        cancelable: true,
        inputType: "insertFromPaste",
        data: text,
        dataTransfer: dt
      });
      var cancelled = !editor.dispatchEvent(beforeEv);
      if (cancelled || txt(editor) === text) {
        return;
      }
    } catch (e) {}

    try {
      document.execCommand("selectAll", false, null);
      if (document.execCommand("insertText", false, text) && txt(editor).length > 0) {
        return;
      }
    } catch (e) {}

    editor.textContent = text;
    editor.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertText", data: text }));
  }

  window.__agyWorkBuddyBridge = {
    emitNow: function() { scheduleEmit(true); },

    sendMessage: function(text) {
      var tries = 0;
      function attempt() {
        var editor = document.querySelector("[data-testid=\"agent-input-box\"] [data-lexical-editor=\"true\"]") ||
          document.querySelector("[data-lexical-editor=\"true\"]") ||
          document.querySelector("[data-testid=\"agent-input-box\"] textarea");
        if (!editor) {
          if (tries === 0) {
            var newBtn = document.querySelector("[data-testid=\"new-conversation-button\"]");
            if (newBtn) newBtn.click();
            else if (typeof window.__agyStartNewConversation === "function") window.__agyStartNewConversation();
          }
          if (tries++ < 10) {
            setTimeout(attempt, 200);
          } else if (window.AgyNativeBridge) {
            window.AgyNativeBridge.onToast("桌面对话输入尚未就绪，请在侧边栏新建或选择对话");
          }
          return;
        }
        try {
          insertTextIntoEditor(editor, text);
          setTimeout(function() {
            var btn = findSubmitButton();
            if (btn && !btn.disabled) {
              btn.click();
            } else {
              editor.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
            }
            scheduleEmit(false);
          }, 80);
        } catch (err) {
          if (window.AgyNativeBridge) window.AgyNativeBridge.onToast("发送失败: " + err);
        }
      }
      attempt();
    },

    stopGeneration: function() {
      var box = document.querySelector("[data-testid=\"agent-input-box\"]");
      if (!box) return;
      var btns = box.querySelectorAll("button");
      for (var i = 0; i < btns.length; i++) {
        var al = (btns[i].getAttribute("aria-label") || txt(btns[i])).toLowerCase();
        if (al.indexOf("stop") >= 0 || al.indexOf("cancel") >= 0 || al.indexOf("停止") >= 0) {
          btns[i].click();
          scheduleEmit(false);
          return;
        }
      }
    },

    undoTurnAt: function(userIdx) {
      var target = document.querySelector("[data-agy-user-idx=\"" + userIdx + "\"]");
      var btns = target ? target.querySelectorAll("button") : [];
      for (var i = 0; i < btns.length; i++) {
        var al = (btns[i].getAttribute("aria-label") || btns[i].getAttribute("title") || txt(btns[i])).toLowerCase();
        if (al.indexOf("undo") >= 0 || al.indexOf("revert") >= 0 || al.indexOf("edit") >= 0) {
          btns[i].click();
          scheduleEmit(false);
          return;
        }
      }
      window.__agyWorkBuddyBridge.undoLastMessage();
    },

    undoLastMessage: function() {
      var groups = document.querySelectorAll(".user-input-buttons-container");
      if (!groups.length) {
        window.AgyNativeBridge && window.AgyNativeBridge.onToast("当前会话无可撤回的用户消息");
        return;
      }
      var last = groups[groups.length - 1];
      var btns = last.querySelectorAll("button");
      for (var i = 0; i < btns.length; i++) {
        var al = (btns[i].getAttribute("aria-label") || btns[i].getAttribute("title") || txt(btns[i])).toLowerCase();
        if (al.indexOf("undo") >= 0 || al.indexOf("revert") >= 0 || al.indexOf("edit") >= 0 || al.indexOf("撤回") >= 0) {
          btns[i].click();
          scheduleEmit(false);
          return;
        }
      }
      if (btns[0]) btns[0].click();
      scheduleEmit(false);
    },

    loadOlderMessages: function() {
      var btn = document.querySelector("[data-agy-older-btn=\"1\"]");
      if (btn) {
        btn.click();
        setTimeout(function() { scheduleEmit(true); }, 350);
      }
    },

    resolveBlocker: function(kind, decision, extraText, selectedIndices) {
      if (kind === "ask") {
        var writeIn = document.querySelector("[data-testid=\"ask-question-writein\"]");
        var inputs = document.querySelectorAll("input[type=\"radio\"], input[type=\"checkbox\"]");
        var idx = 0;
        for (var i = 0; i < inputs.length; i++) {
          var inp = inputs[i];
          if (inp.value === "__write_in__" || inp.getAttribute("data-testid") === "ask-question-writein") continue;
          if (selectedIndices && selectedIndices.indexOf(idx) >= 0 && !inp.checked) {
            inp.click();
          }
          idx++;
        }
        if (extraText && writeIn) {
          writeIn.click();
          writeIn.value = extraText;
          writeIn.dispatchEvent(new Event("input", { bubbles: true }));
        }
        setTimeout(function() {
          var btns = visibleButtons(document.body);
          for (var j = 0; j < btns.length; j++) {
            var low = btns[j].text.toLowerCase();
            if (low.indexOf("submit") >= 0 || low.indexOf("confirm") >= 0 || low.indexOf("continue") >= 0 || low.indexOf("提交") >= 0) {
              btns[j].el.click();
              break;
            }
          }
          scheduleEmit(false);
        }, 80);
        return;
      }

      var btns = visibleButtons(document.body);
      var target = String(decision || "").toLowerCase();
      for (var k = 0; k < btns.length; k++) {
        var bLow = btns[k].text.toLowerCase();
        if (bLow === target || bLow.indexOf(target) >= 0) {
          btns[k].el.click();
          scheduleEmit(false);
          return;
        }
      }
    },

    openConversation: function(cid, href) {
      var row = cid ? (document.querySelector("[data-testid=\"conversation-row-" + cid + "\"]") || document.querySelector("a[href=\"/c/" + cid + "\"]")) : null;
      if (row) {
        var clickTarget = (row.tagName === "A" ? row : row.querySelector("a")) || row;
        clickTarget.click();
        setTimeout(function() { scheduleEmit(true); }, 180);
        return true;
      }
      var dest = href || (cid ? "/c/" + cid : "/");
      return window.__agyWorkBuddyBridge.navigateTo(dest);
    },

    startNewConversation: function(ws, branch, customAgent) {
      var cleanWs = String(ws || "").trim();
      var baseName = cleanWs ? cleanWs.replace(/\\/g, "/").replace(/\/+$/, "").split("/").pop() : "";
      if (baseName && !customAgent) {
        var pBtn = document.querySelector("[data-agy-proj-new=\"" + baseName.toLowerCase() + "\"]");
        if (pBtn) {
          pBtn.click();
          setTimeout(function() { scheduleEmit(true); }, 150);
          return;
        }
      }
      if (!cleanWs && !customAgent) {
        var standBtn = document.querySelector("[data-testid=\"new-conversation-button\"]");
        if (standBtn) {
          standBtn.click();
          setTimeout(function() { scheduleEmit(true); }, 150);
          return;
        }
      }
      var wsUri = cleanWs ? pathToFileUri(cleanWs) : "";
      var searchObj = {};
      if (wsUri) {
        searchObj.ws = wsUri;
      }
      if (branch && branch.trim()) searchObj.branch = branch.trim();
      if (customAgent && customAgent.trim()) searchObj.customSubagent = customAgent.trim();

      if (window.__agyRouter && typeof window.__agyRouter.navigate === "function") {
        try {
          window.__agyRouter.navigate({ to: "/", search: searchObj });
          setTimeout(function() { scheduleEmit(true); }, 120);
          return;
        } catch (e) {}
      }
      var params = [];
      if (wsUri) params.push("ws=" + encodeURIComponent(wsUri));
      if (searchObj.branch) params.push("branch=" + encodeURIComponent(searchObj.branch));
      if (searchObj.customSubagent) params.push("customSubagent=" + encodeURIComponent(searchObj.customSubagent));
      var targetUrl = params.length ? ("/?" + params.join("&")) : "/";
      if (window.history && typeof window.history.pushState === "function") {
        window.history.pushState(null, "", targetUrl);
        window.dispatchEvent(new PopStateEvent("popstate"));
        setTimeout(function() { scheduleEmit(true); }, 120);
      } else {
        window.location.assign(targetUrl);
      }
    },

    navigateTo: function(path) {
      if (!path) return false;
      if (window.__agyRouter && typeof window.__agyRouter.navigate === "function" && path.indexOf("/__agy") !== 0) {
        try {
          window.__agyRouter.navigate({ to: path });
          setTimeout(function() { scheduleEmit(true); }, 150);
          return true;
        } catch (e) {}
      }
      if (window.history && typeof window.history.pushState === "function" && path.indexOf("/__agy") !== 0) {
        window.history.pushState(null, "", path);
        window.dispatchEvent(new PopStateEvent("popstate"));
        setTimeout(function() { scheduleEmit(true); }, 150);
      } else {
        window.location.assign(path);
      }
      return true;
    },

    openArtifact: function(index) {
      var el = document.querySelector("[data-agy-art-idx=\"" + index + "\"]");
      if (el) el.click();
    },

    convAction: function(action, arg) {
      var btns = visibleButtons(document.body);
      for (var i = 0; i < btns.length; i++) {
        var t = btns[i].text.toLowerCase();
        if (action === "delete" && (t === "delete" || t.indexOf("删除") >= 0)) { btns[i].el.click(); return; }
        if (action === "rename" && (t === "rename" || t.indexOf("重命名") >= 0)) { btns[i].el.click(); return; }
      }
      if (action === "new") {
        window.__agyWorkBuddyBridge.startNewConversation(arg, "", "");
      }
    },

    selectModelAndEffort: function(baseLabel, exactCombinedLabel, effortKey) {
      var btn = findModelTriggerBtn();
      var candidates = [];
      if (exactCombinedLabel) candidates.push(exactCombinedLabel);
      if (baseLabel) candidates.push(baseLabel);
      var subList = (!exactCombinedLabel && effortKey) ? [effortKey] : [];
      clickMenuAndPick(btn, candidates, subList);
    },

    setPolicy: function(policyKey) {
      var btn = findPolicyTriggerBtn();
      var matches = [policyKey];
      if (policyKey === "Confirm") matches = ["Confirm", "Ask every"];
      else if (policyKey === "Turbo") matches = ["Turbo", "Always"];
      else matches = ["Auto", "Default"];
      clickMenuAndPick(btn, matches, []);
    },

    selectAgent: function(agentName) {
      var box = document.querySelector("[data-testid=\"agent-input-box\"]");
      var subTrigger = (box && box.querySelector("[data-testid=\"agent-selector-submenu\"]")) || findModelTriggerBtn();
      if (!subTrigger) return;
      clickMenuAndPick(subTrigger, ["agent", agentName], [agentName]);
    },

    openAuxItem: function(kind) {
      var auxToggle = document.querySelector("[data-testid=\"mobile-toggle-aux-sidebar\"], [aria-label*=\"Auxiliary Pane\"]");
      if (auxToggle && !document.querySelector(".aux-drawer-popup, [data-side-panel-body]")) {
        auxToggle.click();
      }
      if (!kind || kind === "home") {
        scheduleEmit(true);
        return;
      }
      setTimeout(function() {
        var needles = [];
        if (kind === "review") needles = ["review", "diff"];
        else if (kind === "openFile") needles = ["open file"];
        else if (kind === "terminal") needles = ["terminal"];
        else if (kind === "sideQuestion") needles = ["side question"];
        var btns = visibleButtons(document.body);
        for (var i = 0; i < btns.length; i++) {
          var low = btns[i].text.toLowerCase();
          for (var j = 0; j < needles.length; j++) {
            if (low.indexOf(needles[j]) >= 0) {
              btns[i].el.click();
              scheduleEmit(true);
              return;
            }
          }
        }
      }, 220);
    },

    pickMenuLabel: function(label) {
      clickMenuAndPick(findModelTriggerBtn(), [label], []);
    }
  };

  try {
    var obs = new MutationObserver(function() { scheduleEmit(false); });
    obs.observe(document.documentElement, { childList: true, subtree: true });
    window.addEventListener("popstate", function() { scheduleEmit(true); });
  } catch (e) {}

  scheduleEmit(true);
})();
        """.trimIndent()

        internal val INSTALL_SCRIPT: String = INSTALL_SCRIPT_A + "\n" + INSTALL_SCRIPT_B
    }
}
