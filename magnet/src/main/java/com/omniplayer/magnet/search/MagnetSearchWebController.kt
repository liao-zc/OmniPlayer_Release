package com.omniplayer.magnet.search

import android.content.Context
import android.os.SystemClock
import android.webkit.WebView
import com.omniplayer.magnet.SearchProviderProfile
import org.json.JSONArray
import org.json.JSONObject

/** Runs provider-agnostic query submission and result scanning inside a search WebView. */
class MagnetSearchWebController(context: Context) {
    private val appContext = context.applicationContext
    private var scannerTemplate: String? = null
    private var lastScanUrl = ""
    private var lastScanAt = 0L

    fun inputPresenceScript(profile: SearchProviderProfile?): String {
        val quotedSelectors = JSONArray(selectors(profile)).toString()
        return """(function(){const selectors=$quotedSelectors;const blocked=/(?:user|email|pass|captcha|verify|code|phone|login)/i;return [...document.querySelectorAll(selectors.join(','))].some(e=>{const s=getComputedStyle(e);const hint=[e.name,e.id,e.placeholder,e.getAttribute('aria-label')||''].join(' ');return e.offsetWidth>0&&!e.disabled&&!e.readOnly&&!blocked.test(hint)&&s.visibility!=='hidden'&&s.display!=='none';});})()"""
    }

    fun submitQuery(view: WebView?, query: String, profile: SearchProviderProfile?, onSubmissionStarted: (String) -> Unit) {
        if (view == null) return
        view.url?.takeIf(String::isNotBlank)?.let(onSubmissionStarted)
        view.evaluateJavascript(submissionScript(query, profile), null)
    }

    fun scan(view: WebView?, query: String, profile: SearchProviderProfile?, session: Long, force: Boolean = false) {
        if (view == null) return
        val currentUrl = view.url.orEmpty()
        val now = SystemClock.uptimeMillis()
        if (!force && currentUrl == lastScanUrl && now - lastScanAt < 800L) return
        lastScanUrl = currentUrl
        lastScanAt = now
        val profileJson = profile?.toScannerJson()?.toString() ?: JSONObject().toString()
        val template = scannerTemplate ?: appContext.assets.open("magnet-search.js")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
            .also { scannerTemplate = it }
        view.evaluateJavascript(template
            .replace("__QUERY_JSON__", JSONObject.quote(query))
            .replace("__PROFILE_JSON__", profileJson)
            .replace("__SESSION_JSON__", session.toString()), null)
    }

    private fun selectors(profile: SearchProviderProfile?): List<String> =
        profile?.queryInputSelectors?.takeIf { it.isNotEmpty() }
            ?: listOf("input[type=search]", "input[type=text]", "input:not([type])", "textarea")

    private fun submissionScript(query: String, profile: SearchProviderProfile?): String {
        val quoted = JSONObject.quote(query)
        val quotedSelectors = JSONArray(selectors(profile)).toString()
        return """(function() {
            const query = $quoted;
            const selectors = $quotedSelectors;
            let attempts = 0;
            const timer = setInterval(function() {
                if (++attempts > 50) { clearInterval(timer); return; }
                const blocked = /(?:user|email|pass|captcha|verify|code|phone|login)/i;
                const inputs = [...document.querySelectorAll(selectors.join(','))]
                    .filter(element => {
                        const style = getComputedStyle(element);
                        const hint = [element.name, element.id, element.placeholder,
                            element.getAttribute('aria-label') || ''].join(' ');
                        return element.offsetWidth > 0 && !element.disabled && !element.readOnly &&
                            style.visibility !== 'hidden' && style.display !== 'none' && !blocked.test(hint);
                    });
                const score = element => {
                    const hint = [element.name, element.id, element.placeholder,
                        element.getAttribute('aria-label') || ''].join(' ');
                    let value = element.matches('input[type=search]') ? 100 : 0;
                    if (/(?:^|[_-])(q|wd|kw|query|keyword|search|key|word)(?:$|[_-])/i.test(hint)) value += 80;
                    if (element.form && element.form.querySelector('button[type=submit],input[type=submit],button[lay-submit]')) value += 20;
                    if (element.matches('textarea')) value -= 10;
                    return value;
                };
                const input = inputs.sort((a, b) => score(b) - score(a))[0];
                if (!input) return;
                const form = input.form;
                if (form && !input.name && form.hasAttribute('onsubmit') &&
                    typeof window.onSubmit !== 'function') return;
                const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
                setter.call(input, query);
                input.dispatchEvent(new Event('input', {bubbles: true}));
                input.dispatchEvent(new Event('change', {bubbles: true}));
                if (input.value !== query) return;
                clearInterval(timer);
                const button = form && form.querySelector(
                    'button[type=submit],input[type=submit],button[lay-submit],button:not([type])'
                );
                if (button) button.click();
                else if (form) {
                    if (form.requestSubmit) form.requestSubmit();
                    else form.submit();
                } else input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}));
                const submittedUrl = location.href;
                setTimeout(function() {
                    if (location.href === submittedUrl && window.FreeMagnetResults &&
                        typeof window.FreeMagnetResults.onSearchSubmitted === 'function') {
                        window.FreeMagnetResults.onSearchSubmitted(location.href);
                    }
                }, 500);
            }, 250);
        })()"""
    }
}
