package com.jiannuoc.antigravityremote

import android.webkit.JavascriptInterface
import android.webkit.WebView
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
    val unread: Boolean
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

data class WebBridgeSnapshot(
    val route: String = "/",
    val title: String = "Antigravity 会话",
    val workspace: String = "",
    val branch: String = "",
    val streaming: Boolean = false,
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
            if (t.isNotEmpty()) {
                convs.add(
                    WebConversationSummary(
                        id = c.optString("id").ifBlank { c.optString("href") },
                        title = t,
                        href = c.optString("href"),
                        projectName = c.optString("projectName").trim(),
                        projectPath = c.optString("projectPath").trim(),
                        branch = c.optString("branch").trim(),
                        updatedTime = c.optString("updatedTime").trim(),
                        active = c.optBoolean("active", false),
                        unread = c.optBoolean("unread", false)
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
            title = obj.optString("title", "Antigravity 会话").ifBlank { "Antigravity 会话" },
            workspace = obj.optString("workspace", ""),
            branch = obj.optString("branch", ""),
            streaming = obj.optBoolean("streaming", false),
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
            blocker = blocker,
            artifacts = artifacts,
            subagents = subagents,
            bgTasks = bgTasks
        )
    }

    companion object {
        const val BRIDGE_NAME = "AgyNativeBridge"

        fun install(webView: WebView) {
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

        private val INSTALL_SCRIPT = """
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

  var styleId = "agy-workbuddy-flat-css";
  if (!document.getElementById(styleId)) {
    var st = document.createElement("style");
    st.id = styleId;
    st.textContent = "" +
      ":root, html, body, #root { background: #F4F6FB !important; color: #0F172A !important; color-scheme: light !important; }" +
      "[data-testid=\"agent-input-box\"] { " +
      "  position: fixed !important; left: -9999px !important; top: 0 !important; " +
      "  width: 340px !important; opacity: 0.001 !important; pointer-events: none !important; " +
      "}" +
      "body.agy-native-chrome [data-testid=\"mobile-back-to-home\"], " +
      "body.agy-native-chrome [data-testid=\"mobile-toggle-sidebar\"] { opacity: 0.01 !important; }" +
      "body.agy-native-chrome header:has([data-testid=\"mobile-toggle-sidebar\"]):not(:has([data-testid=\"conversation-view\"])), " +
      "body.agy-native-chrome div:has(> [data-testid=\"mobile-toggle-sidebar\"]):not(:has([data-testid=\"conversation-view\"])):not(:has(.aux-drawer-popup)) { " +
      "  height: 0 !important; min-height: 0 !important; overflow: hidden !important; " +
      "  margin: 0 !important; padding: 0 !important; border: none !important; " +
      "}" +
      "body.agy-bridge-probing [role=\"menu\"], " +
      "body.agy-bridge-probing [role=\"listbox\"], " +
      "body.agy-bridge-probing [data-radix-popper-content-wrapper] { " +
      "  opacity: 0.001 !important; pointer-events: none !important; " +
      "}" +
      "body.agy-native-chrome .rounded-xl, body.agy-native-chrome .rounded-2xl { border-radius: 20px !important; }" +
      "body.agy-native-chrome pre, body.agy-native-chrome code { border-radius: 14px !important; }";
    (document.head || document.documentElement).appendChild(st);
  }

  function applyChromeVisibility() {
    enforceLightTheme();
    var p = (window.location.pathname || "/").toLowerCase();
    var inSpecialRoute = p.indexOf("/settings") === 0 || p.indexOf("/onboarding") === 0 || p.indexOf("/__agy") === 0;
    if (!inSpecialRoute) {
      document.body && document.body.classList.add("agy-native-chrome");
    } else {
      document.body && document.body.classList.remove("agy-native-chrome");
    }
  }

  function txt(el) {
    return (el && (el.innerText || el.textContent) || "").replace(/\s+/g, " ").trim();
  }

  function findReduxStore() {
    if (window.__agyStoreRef && typeof window.__agyStoreRef.getState === "function") {
      return window.__agyStoreRef;
    }
    try {
      var root = document.getElementById("root") || document.body;
      if (!root) return null;
      var startFiber = null;
      var keys = Object.keys(root);
      for (var i = 0; i < keys.length; i++) {
        var k = keys[i];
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
      while (queue.length > 0 && visited < 1200) {
        var node = queue.shift();
        if (!node) continue;
        visited++;
        var candidates = [];
        if (node.memoizedProps) {
          candidates.push(node.memoizedProps.store);
          if (node.memoizedProps.value && node.memoizedProps.value.store) {
            candidates.push(node.memoizedProps.value.store);
          }
        }
        if (node.stateNode && node.stateNode.store) {
          candidates.push(node.stateNode.store);
        }
        if (node.memoizedState && node.memoizedState.memoizedState) {
          candidates.push(node.memoizedState.memoizedState);
        }
        for (var c = 0; c < candidates.length; c++) {
          var cand = candidates[c];
          if (cand && typeof cand.getState === "function" && typeof cand.dispatch === "function") {
            window.__agyStoreRef = cand;
            return cand;
          }
        }
        if (node.child) queue.push(node.child);
        if (node.sibling) queue.push(node.sibling);
      }
    } catch (e) {}
    return null;
  }

  function visibleButtons(root) {
    var out = [];
    var all = (root || document).querySelectorAll("button, [role=\"button\"]");
    for (var i = 0; i < all.length; i++) {
      var b = all[i];
      if (!b || b.disabled) continue;
      if (b.closest("[data-testid=\"agent-input-box\"]")) continue;
      var t = txt(b);
      if (t) out.push({ el: b, text: t });
    }
    return out;
  }

  function detectBlocker() {
    var writeIn = document.querySelector("[data-testid=\"ask-question-writein\"]");
    var radios = document.querySelectorAll("input[type=\"radio\"], input[type=\"checkbox\"]");
    if (writeIn || radios.length > 0) {
      var container = (writeIn && writeIn.closest("form, [role=\"dialog\"], .rounded-xl, .rounded-2xl, div")) ||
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
      var titleEl = container.querySelector("h1, h2, h3, h4, p, [role=\"heading\"]");
      var qTitle = txt(titleEl) || "请确认下方选项或补充说明";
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

    var btns = visibleButtons(document.body);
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

    if (allowBtn && (hasReject || allowBtn.el.closest("pre, [class*=\"terminal\"], [class*=\"command\"], [role=\"dialog\"]") || allowBtn.el.parentElement)) {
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
        var mMatch = t.match(/^(.*?)\s*\((Low|Medium|High|Minimal|Thinking)\)\s*$/i);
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

  function extractProjectsAndConversations(storeState) {
    var projects = [];
    var seenProj = {};
    var convs = [];
    var seenHref = {};

    function addProject(name, path, branches) {
      var cleanPath = String(path || "").trim();
      var cleanName = String(name || "").trim();
      if (!cleanName && cleanPath) {
        var parts = cleanPath.replace(/\\/g, "/").split("/");
        cleanName = parts[parts.length - 1] || cleanPath;
      }
      if (!cleanName && !cleanPath) return;
      var key = (cleanPath || cleanName).toLowerCase();
      if (seenProj[key]) return;
      seenProj[key] = true;
      projects.push({
        id: cleanPath || cleanName,
        name: cleanName,
        path: cleanPath,
        branches: Array.isArray(branches) && branches.length ? branches : ["main"]
      });
    }

    // 1. Inspect store state defensively if available
    try {
      if (storeState && typeof storeState === "object") {
        var wsList = storeState.projects || storeState.workspaces || storeState.workspaceFolders || [];
        if (Array.isArray(wsList)) {
          for (var w = 0; w < wsList.length; w++) {
            var item = wsList[w];
            if (!item) continue;
            var pObj = item.project || item;
            var pName = pObj.name || pObj.label || "";
            var pPath = pObj.fsPath || pObj.path || pObj.uri || "";
            if (typeof pPath === "string" && pPath.indexOf("file:///") === 0) {
              pPath = decodeURIComponent(pPath.slice(8)).replace(/\//g, "\\");
            }
            addProject(pName, pPath, pObj.branches || []);
          }
        }
      }
    } catch (e) {}

    // 2. Scrape conversation rows from DOM
    var rows = document.querySelectorAll("[data-testid^=\"conversation-row-\"], a[href*=\"conversation\"], a[href*=\"cascade\"], a[href*=\"?project=\"]");
    for (var i = 0; i < rows.length; i++) {
      var el = rows[i];
      var link = el.tagName === "A" ? el : el.querySelector("a[href]");
      var href = (link && link.getAttribute("href")) || el.getAttribute("data-href") || "";
      if (!href || href === "#" || href.indexOf("/__agy") === 0) continue;
      if (href.indexOf("conversation") < 0 && href.indexOf("cascade") < 0 && href.indexOf("project=") < 0) continue;
      if (seenHref[href]) continue;
      seenHref[href] = true;

      var titleText = txt(link || el).slice(0, 64);
      if (!titleText) continue;

      var projParam = "";
      var branchVal = "";
      try {
        var u = new URL(href, window.location.origin);
        projParam = u.searchParams.get("project") || u.searchParams.get("ws") || "";
        branchVal = u.searchParams.get("branch") || "";
      } catch (e) {}

      var projName = "";
      var projPath = "";
      if (projParam && projParam !== "outside-of-project") {
        projPath = projParam;
        var norm = projParam.replace(/\\/g, "/").replace(/\/+$/, "");
        var segs = norm.split("/");
        projName = segs[segs.length - 1] || projParam;
        addProject(projName, projPath, branchVal ? [branchVal] : ["main"]);
      }

      var unread = !!el.querySelector("[data-testid*=\"unread\"], .bg-blue-500, .bg-primary");
      convs.push({
        id: href,
        title: titleText,
        href: href,
        projectName: projName,
        projectPath: projPath,
        branch: branchVal,
        updatedTime: "",
        active: (window.location.pathname + window.location.search) === href,
        unread: unread
      });
    }

    return { projects: projects, conversations: convs };
  }

  function extractWorkspaceAndBranch() {
    var ws = "";
    var br = "";
    try {
      var sp = new URLSearchParams(window.location.search || "");
      var qWs = sp.get("project") || sp.get("ws") || "";
      if (qWs && qWs !== "outside-of-project") ws = qWs;
      br = sp.get("branch") || "";
    } catch (e) {}
    if (!ws) {
      var bc = document.querySelector("[data-testid=\"workspace-breadcrumb\"], [data-testid=\"project-name\"]");
      if (bc) ws = txt(bc);
    }
    return { workspace: ws, branch: br };
  }

  function extractSubagentsAndTasks() {
    var subagents = [];
    var seenSa = {};
    var cards = document.querySelectorAll("[data-testid*=\"swarm\"], [data-testid*=\"subagent\"], button, a");
    for (var i = 0; i < cards.length; i++) {
      var el = cards[i];
      if (el.closest("[data-testid=\"agent-input-box\"]")) continue;
      var t = txt(el);
      if (!t || t.length > 90) continue;
      if (t.indexOf("Swarm") >= 0 || t.indexOf("Subagent") >= 0) {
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
    applyChromeVisibility();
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
    var hEl = document.querySelector("header h1, header h2, [data-testid=\"conversation-title\"]");
    if (hEl) title = txt(hEl);
    if (!title) title = document.title || "Antigravity 会话";

    var store = findReduxStore();
    var storeState = null;
    try { storeState = store ? store.getState() : null; } catch (e) {}

    var rawModelConfigs = [];
    var userEmail = "";
    try {
      if (storeState && storeState.userStatus) {
        userEmail = storeState.userStatus.email || "";
        if (storeState.userStatus.cascadeModelConfigData && Array.isArray(storeState.userStatus.cascadeModelConfigData.clientModelConfigs)) {
          rawModelConfigs = storeState.userStatus.cascadeModelConfigData.clientModelConfigs;
        }
      }
    } catch (e) {}

    var tree = extractProjectsAndConversations(storeState);
    var locMeta = extractWorkspaceAndBranch();
    var composerMeta = extractComposerMeta();
    var auxMeta = extractSubagentsAndTasks();

    var artifacts = [];
    var artBtns = document.querySelectorAll("button, a");
    var artIdx = 0;
    for (var m = 0; m < artBtns.length; m++) {
      var at = txt(artBtns[m]);
      if (!at || at.length > 48) continue;
      if (at.indexOf(".md") >= 0 || at.indexOf("Artifact") >= 0 || at.indexOf("Diff") >= 0 || at.indexOf("Plan") >= 0) {
        if (!artBtns[m].closest("[data-testid=\"agent-input-box\"]")) {
          artBtns[m].setAttribute("data-agy-art-idx", String(artIdx));
          artifacts.push({ title: at, kind: at.indexOf("Diff") >= 0 ? "diff" : "artifact", index: artIdx });
          artIdx++;
          if (artIdx >= 10) break;
        }
      }
    }

    var userMsgs = document.querySelectorAll(".user-input-buttons-container");

    return {
      route: window.location.pathname + window.location.search,
      title: title.slice(0, 64),
      workspace: locMeta.workspace,
      branch: locMeta.branch,
      streaming: streaming,
      composerReady: !!editor,
      activeModel: composerMeta.model,
      activeEffort: composerMeta.effort,
      activePolicy: composerMeta.policy,
      activeAgent: composerMeta.agent,
      userEmail: userEmail,
      userMessageCount: userMsgs.length,
      projects: tree.projects,
      conversations: tree.conversations.slice(0, 40),
      rawModelConfigs: rawModelConfigs,
      agents: [],
      blocker: detectBlocker(),
      artifacts: artifacts,
      subagents: auxMeta.subagents,
      bgTasks: auxMeta.bgTasks
    };
  }

  var emitTimer = 0;
  function scheduleEmit() {
    if (emitTimer) return;
    emitTimer = setTimeout(function() {
      emitTimer = 0;
      try {
        var snap = collectSnapshot();
        if (window.AgyNativeBridge && typeof window.AgyNativeBridge.onBridgeState === "function") {
          window.AgyNativeBridge.onBridgeState(JSON.stringify(snap));
        }
      } catch (e) {}
    }, 280);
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
    document.body && document.body.classList.add("agy-bridge-probing");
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
                document.body && document.body.classList.remove("agy-bridge-probing");
                scheduleEmit();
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
          document.body && document.body.classList.remove("agy-bridge-probing");
          scheduleEmit();
        }
      }
    }, 150);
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

  window.__agyWorkBuddyBridge = {
    emitNow: scheduleEmit,

    sendMessage: function(text) {
      var tries = 0;
      function attempt() {
        var editor = document.querySelector("[data-testid=\"agent-input-box\"] [data-lexical-editor=\"true\"]") ||
          document.querySelector("[data-lexical-editor=\"true\"]") ||
          document.querySelector("[data-testid=\"agent-input-box\"] textarea");
        if (!editor) {
          if (tries === 0 && typeof window.__agyStartNewConversation === "function") {
            window.__agyStartNewConversation();
          }
          if (tries++ < 8) {
            setTimeout(attempt, 200);
          } else if (window.AgyNativeBridge) {
            window.AgyNativeBridge.onToast("桌面对话尚未就绪，请在左侧边栏选择或新建对话");
          }
          return;
        }
        try {
          editor.focus({ preventScroll: true });
          editor.dispatchEvent(new FocusEvent("focusin", { bubbles: true }));
          if (editor.tagName === "TEXTAREA") {
            var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, "value").set;
            setter.call(editor, text);
            editor.dispatchEvent(new Event("input", { bubbles: true }));
          } else {
            document.execCommand("selectAll", false, null);
            var ok = document.execCommand("insertText", false, text);
            if (!ok) {
              editor.textContent = text;
              editor.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertText", data: text }));
            }
          }
          setTimeout(function() {
            var btn = findSubmitButton();
            if (btn && !btn.disabled) {
              btn.click();
            } else {
              editor.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
            }
            scheduleEmit();
          }, 90);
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
          scheduleEmit();
          return;
        }
      }
    },

    undoLastMessage: function() {
      var groups = document.querySelectorAll(".user-input-buttons-container");
      if (!groups.length) {
        window.AgyNativeBridge && window.AgyNativeBridge.onToast("当前页面无可撤回的用户消息");
        return;
      }
      var last = groups[groups.length - 1];
      var btns = last.querySelectorAll("button");
      for (var i = 0; i < btns.length; i++) {
        var al = (btns[i].getAttribute("aria-label") || btns[i].getAttribute("title") || txt(btns[i])).toLowerCase();
        if (al.indexOf("undo") >= 0 || al.indexOf("revert") >= 0 || al.indexOf("edit") >= 0 || al.indexOf("撤回") >= 0) {
          btns[i].click();
          scheduleEmit();
          return;
        }
      }
      if (btns[0]) btns[0].click();
      scheduleEmit();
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
            if (low.indexOf("submit") >= 0 || low.indexOf("confirm") >= 0 || low.indexOf("提交") >= 0) {
              btns[j].el.click();
              break;
            }
          }
          scheduleEmit();
        }, 80);
        return;
      }

      var btns = visibleButtons(document.body);
      var target = decision.toLowerCase();
      for (var k = 0; k < btns.length; k++) {
        var bLow = btns[k].text.toLowerCase();
        if (bLow === target || bLow.indexOf(target) >= 0) {
          btns[k].el.click();
          scheduleEmit();
          return;
        }
      }
    },

    startNewConversation: function(ws, branch, customAgent) {
      var proj = ws && ws.trim() ? ws.trim() : "outside-of-project";
      var params = ["project=" + encodeURIComponent(proj)];
      if (proj !== "outside-of-project") {
        params.push("ws=" + encodeURIComponent(proj));
      }
      if (branch && branch.trim()) {
        params.push("branch=" + encodeURIComponent(branch.trim()));
      }
      if (customAgent && customAgent.trim()) {
        params.push("customSubagent=" + encodeURIComponent(customAgent.trim()));
      }
      var targetUrl = "/?" + params.join("&");
      if (window.__agyRouter && typeof window.__agyRouter.navigate === "function") {
        try {
          var searchObj = { project: proj };
          if (proj !== "outside-of-project") searchObj.ws = proj;
          if (branch && branch.trim()) searchObj.branch = branch.trim();
          if (customAgent && customAgent.trim()) searchObj.customSubagent = customAgent.trim();
          window.__agyRouter.navigate({ to: "/", search: searchObj });
          scheduleEmit();
          return;
        } catch (e) {}
      }
      if (typeof window.__agyStartNewConversation === "function" && proj === "outside-of-project" && !customAgent) {
        window.__agyStartNewConversation();
      } else {
        window.location.assign(targetUrl);
      }
      scheduleEmit();
    },

    navigateTo: function(path) {
      if (!path) return;
      if (window.__agyRouter && typeof window.__agyRouter.navigate === "function" && path.indexOf("/__agy") !== 0) {
        try {
          window.__agyRouter.navigate({ to: path });
          scheduleEmit();
          return;
        } catch (e) {}
      }
      window.location.assign(path);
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
        scheduleEmit();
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
              scheduleEmit();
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
    var obs = new MutationObserver(scheduleEmit);
    obs.observe(document.documentElement, { childList: true, subtree: true, attributes: true });
    window.addEventListener("popstate", scheduleEmit);
  } catch (e) {}

  scheduleEmit();
})();
        """.trimIndent()
    }
}
