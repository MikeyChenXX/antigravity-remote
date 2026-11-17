package com.jiannuoc.antigravityremote

import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

data class WebConversationSummary(
    val title: String,
    val href: String,
    val group: String,
    val active: Boolean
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

data class WebBridgeSnapshot(
    val route: String = "/",
    val title: String = "Antigravity 会话",
    val workspace: String = "",
    val streaming: Boolean = false,
    val composerReady: Boolean = false,
    val activeModel: String = "",
    val userMessageCount: Int = 0,
    val conversations: List<WebConversationSummary> = emptyList(),
    val blocker: WebBlockerState? = null,
    val artifacts: List<WebArtifactItem> = emptyList()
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
        val convs = mutableListOf<WebConversationSummary>()
        val convArr = obj.optJSONArray("conversations") ?: JSONArray()
        for (i in 0 until convArr.length()) {
            val c = convArr.optJSONObject(i) ?: continue
            val t = c.optString("title").trim()
            if (t.isNotEmpty()) {
                convs.add(
                    WebConversationSummary(
                        title = t,
                        href = c.optString("href"),
                        group = c.optString("group", "会话"),
                        active = c.optBoolean("active", false)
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

        return WebBridgeSnapshot(
            route = obj.optString("route", "/"),
            title = obj.optString("title", "Antigravity 会话").ifBlank { "Antigravity 会话" },
            workspace = obj.optString("workspace", ""),
            streaming = obj.optBoolean("streaming", false),
            composerReady = obj.optBoolean("composerReady", false),
            activeModel = obj.optString("activeModel", ""),
            userMessageCount = obj.optInt("userMessageCount", 0),
            conversations = convs,
            blocker = blocker,
            artifacts = artifacts
        )
    }

    companion object {
        const val BRIDGE_NAME = "AgyNativeBridge"

        fun install(webView: WebView) {
            webView.evaluateJavascript(INSTALL_SCRIPT, null)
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

        fun startNewConversation(webView: WebView, workspacePath: String) {
            val quoted = JSONObject.quote(workspacePath)
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.startNewConversation($quoted);", null)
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

        fun setExecutionMode(webView: WebView, mode: String) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.setMode(" + JSONObject.quote(mode) + ");", null)
        }

        fun selectModelOrAgent(webView: WebView, label: String) {
            webView.evaluateJavascript("window.__agyWorkBuddyBridge && window.__agyWorkBuddyBridge.pickMenuLabel(" + JSONObject.quote(label) + ");", null)
        }

        private val INSTALL_SCRIPT = """
(function() {
  if (window.__agyWorkBuddyBridge) {
    window.__agyWorkBuddyBridge.emitNow();
    return;
  }

  var styleId = "agy-workbuddy-flat-css";
  if (!document.getElementById(styleId)) {
    var st = document.createElement("style");
    st.id = styleId;
    st.textContent = "" +
      "html, body, #root { background: #0E1117 !important; color: #F1F5F9 !important; }" +
      "[data-testid=\"agent-input-box\"] { " +
      "  position: fixed !important; left: -9999px !important; top: 0 !important; " +
      "  width: 340px !important; opacity: 0.001 !important; pointer-events: none !important; " +
      "}" +
      "body.agy-native-chrome [data-testid=\"mobile-back-to-home\"], " +
      "body.agy-native-chrome [data-testid=\"mobile-toggle-sidebar\"] { opacity: 0.02 !important; }" +
      "body.agy-native-chrome .border, body.agy-native-chrome [class*=\"border-\"] { border-color: transparent !important; }" +
      "body.agy-native-chrome .rounded-xl, body.agy-native-chrome .rounded-2xl { border-radius: 22px !important; }" +
      "body.agy-native-chrome pre, body.agy-native-chrome code { border-radius: 14px !important; }";
    (document.head || document.documentElement).appendChild(st);
  }

  function applyChromeVisibility() {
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
    // 1. Check ask_question modal/card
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
      var qTitle = txt(titleEl) || "请确认下方选项或自定义补充说明";
      if (opts.length > 0 || writeIn) {
        return {
          kind: "ask",
          title: qTitle,
          subtitle: isMulti ? "可多选 + 手写补充" : "单选 + 手写补充",
          commandText: "",
          isMultiSelect: isMulti,
          options: opts,
          buttons: ["提交回答"]
        };
      }
    }

    // 2. Check Google sign-in / OAuth prompt
    var signInBanner = document.querySelector("[data-testid=\"mobile-signin-banner\"], [href*=\"/__agy/signin\"]");
    if (signInBanner && signInBanner.offsetParent !== null) {
      return {
        kind: "oauth",
        title: "桌面端账号需要 OAuth 授权",
        subtitle: "完成网页登录后贴回回调地址即可",
        commandText: "",
        isMultiSelect: false,
        options: [],
        buttons: ["打开授权页", "提交回调"]
      };
    }

    // 3. Check Run Command / Allow / Reject and Plan Proceed buttons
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
      } else if (low === "proceed" || low.indexOf("approve") >= 0 || low.indexOf("执行") >= 0 || low.indexOf("确认计划") >= 0) {
        proceedBtn = btns[j];
      }
    }

    if (allowBtn && (hasReject || allowBtn.el.closest("pre, [class*=\"terminal\"], [class*=\"command\"], [role=\"dialog\"]") || allowBtn.el.parentElement)) {
      var card = allowBtn.el.closest("[role=\"dialog\"], .rounded-xl, .rounded-2xl, [class*=\"card\"]") || allowBtn.el.parentElement.parentElement;
      var codeEl = card && card.querySelector("pre, code");
      return {
        kind: "cmd",
        title: "桌面端请求执行操作或命令",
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
        title: "实施计划等待确认",
        subtitle: txt(pCard).slice(0, 140),
        commandText: "",
        isMultiSelect: false,
        options: [],
        buttons: [proceedBtn.text]
      };
    }

    return null;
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

    var convs = [];
    var links = document.querySelectorAll("a[href]");
    var seen = {};
    for (var k = 0; k < links.length; k++) {
      var href = links[k].getAttribute("href") || "";
      if (!href || href === "#" || href.indexOf("/__agy") === 0) continue;
      if (href.indexOf("conversation") >= 0 || href.indexOf("cascade") >= 0 || href.indexOf("?project=") >= 0) {
        var ct = txt(links[k]);
        if (ct && !seen[href]) {
          seen[href] = true;
          convs.push({
            title: ct.slice(0, 60),
            href: href,
            group: href.indexOf("project=") >= 0 ? "工作区" : "最近会话",
            active: window.location.pathname + window.location.search === href
          });
        }
      }
    }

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
    var modelLabel = "";
    if (inputBox) {
      var modelBtn = inputBox.querySelector("[data-testid*=\"model\"], [aria-label*=\"Model\"]");
      if (modelBtn) modelLabel = txt(modelBtn);
    }

    return {
      route: window.location.pathname + window.location.search,
      title: title.slice(0, 64),
      workspace: "",
      streaming: streaming,
      composerReady: !!editor,
      activeModel: modelLabel,
      userMessageCount: userMsgs.length,
      conversations: convs.slice(0, 30),
      blocker: detectBlocker(),
      artifacts: artifacts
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
    }, 320);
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
            window.AgyNativeBridge.onToast("桌面会话页面尚未打开，请在抽屉选择或新建对话");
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

    startNewConversation: function(ws) {
      if (typeof window.__agyStartNewConversation === "function") {
        window.__agyStartNewConversation();
      } else {
        var btn = document.querySelector("[data-testid=\"new-conversation-button\"]");
        if (btn) btn.click();
        else window.location.assign("/?project=" + encodeURIComponent(ws || "outside-of-project"));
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
        window.__agyWorkBuddyBridge.startNewConversation(arg);
      }
    },

    setMode: function(mode) {
      var btns = visibleButtons(document.body);
      var mLow = (mode || "").toLowerCase();
      for (var i = 0; i < btns.length; i++) {
        if (btns[i].text.toLowerCase() === mLow) {
          btns[i].el.click();
          scheduleEmit();
          return;
        }
      }
    },

    pickMenuLabel: function(label) {
      var box = document.querySelector("[data-testid=\"agent-input-box\"]");
      if (!box) return;
      var btns = box.querySelectorAll("button");
      for (var i = 0; i < btns.length; i++) {
        var t = txt(btns[i]);
        if (t && (t.indexOf("Gemini") >= 0 || t.indexOf("Claude") >= 0 || t.indexOf("GPT") >= 0 || t.indexOf("Model") >= 0)) {
          btns[i].click();
          setTimeout(function() {
            var items = document.querySelectorAll("[role=\"menuitem\"], [role=\"option\"], button");
            for (var j = 0; j < items.length; j++) {
              if (txt(items[j]).toLowerCase().indexOf(label.toLowerCase()) >= 0) {
                items[j].click();
                break;
              }
            }
            scheduleEmit();
          }, 150);
          return;
        }
      }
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
