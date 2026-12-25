package com.example.webedge

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Native side of the opt-in R3.3 real-web stability observer protocol.
 *
 * The observer uses the existing WebMessageListener (`__summitNative`) with a
 * per-WebView secret that is embedded only in a document-start closure, never
 * exposed to page scripts. A document first asks for a challenge at window load;
 * it may certify SUPPORTED only by echoing a random, single-use challenge nonce.
 * Messages carry only a fixed opcode, a random per-document token and fixed
 * numeric state codes; no page content or URL is ever sent to native.
 */
internal object RealWebThumbnailReuseObserver {
    const val OP = "rw"
    const val HELLO = 0
    const val SUPPORTED = 1
    const val CHANGED = 2
    const val UNSUPPORTED = 3

    private const val SECRET_BYTES = 16
    private const val HEX_CHARS = SECRET_BYTES * 2
    private const val CHALLENGE_PREFIX = "rwc:"
    private const val MIN_TOKEN_LENGTH = 16
    private const val MAX_TOKEN_LENGTH = 64
    private val secureRandom = SecureRandom()

    fun newSecret(): String = randomHex()

    fun newNonce(): String = randomHex()

    private fun randomHex(): String {
        val bytes = ByteArray(SECRET_BYTES)
        secureRandom.nextBytes(bytes)
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and 0xff
            chars[i * 2] = hex[value ushr 4]
            chars[i * 2 + 1] = hex[value and 0x0f]
        }
        return String(chars)
    }

    fun isValidSecret(value: String?): Boolean = isValidHex(value, HEX_CHARS)

    fun isValidNonce(value: String?): Boolean = isValidHex(value, HEX_CHARS)

    fun secretMatches(expected: String?, candidate: String?): Boolean {
        if (!isValidSecret(expected) || candidate == null) return false
        return MessageDigest.isEqual(
            expected!!.toByteArray(Charsets.UTF_8),
            candidate.toByteArray(Charsets.UTF_8)
        )
    }

    fun isValidToken(token: String?): Boolean {
        if (token == null || token.length !in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH) return false
        return token.all { it in '0'..'9' || it in 'a'..'f' }
    }

    fun challengeMessage(nonce: String): String {
        require(isValidNonce(nonce)) { "invalid observer nonce" }
        return CHALLENGE_PREFIX + nonce
    }

    fun challengeNonce(message: String?): String? {
        if (message == null || message.length != CHALLENGE_PREFIX.length + HEX_CHARS) return null
        if (!message.startsWith(CHALLENGE_PREFIX)) return null
        val nonce = message.substring(CHALLENGE_PREFIX.length)
        return nonce.takeIf(::isValidNonce)
    }

    private fun isValidHex(value: String?, length: Int): Boolean =
        value != null && value.length == length &&
            value.all { it in '0'..'9' || it in 'a'..'f' }

    fun script(secret: String): String {
        require(isValidSecret(secret)) { "invalid observer secret" }
        return OBSERVER_SCRIPT.replace("__SUMMIT_RW_SECRET__", secret)
    }

    private const val OBSERVER_SCRIPT = """(function(){
 if (window.top !== window) return;
 var WINDOW = window;
 var DOC = document;
 var native = WINDOW.__summitNative;
 if (!native || typeof native.postMessage !== 'function') return;
 var post = native.postMessage.bind(native);
 var stringify = JSON.stringify;
 var StringCtor = WINDOW.String;
 var ObjectCtor = WINDOW.Object;
 var ReflectCtor = WINDOW.Reflect;
 var reflectApply = ReflectCtor && ReflectCtor.apply;
 var constructFn = ReflectCtor && ReflectCtor.construct;
 var ProxyCtor = WINDOW.Proxy;
 if (typeof reflectApply !== 'function') return;
 var getOwnPropertyDescriptor = ObjectCtor.getOwnPropertyDescriptor;
 var getOwnPropertyNames = ObjectCtor.getOwnPropertyNames;
 var getPrototypeOf = ObjectCtor.getPrototypeOf;
 var defineProperty = ObjectCtor.defineProperty;
 var parseFloatFn = parseFloat;
 var strSplit = StringCtor.prototype.split;
 var strLower = StringCtor.prototype.toLowerCase;
 var strIndexOf = StringCtor.prototype.indexOf;
 var strSubstring = StringCtor.prototype.substring;
 var strCharCodeAt = StringCtor.prototype.charCodeAt;
 var strTrim = StringCtor.prototype.trim;
 var SECRET = '__SUMMIT_RW_SECRET__';
 var TOKEN = randomToken();
 var MO = WINDOW.MutationObserver || WINDOW.WebKitMutationObserver;
 var observer = null;
 var observeMO = null, takeMO = null, disconnectMO = null;
 var degraded = 0;
 var result = 0;
 var loaded = false;
 var finished = false;
 var challenge = null;
 var answered = null;
 var maxNodes = 1800;
 var maxAttributes = 12000;
 var badTags = {
    video: 1, audio: 1, canvas: 1, iframe: 1, frame: 1, frameset: 1,
    object: 1, embed: 1, applet: 1, svg: 1, math: 1, marquee: 1,
    input: 1, textarea: 1, select: 1, option: 1,
    progress: 1, meter: 1, dialog: 1, details: 1, summary: 1,
    source: 1, track: 1, portal: 1, template: 1, fencedframe: 1
 };
 function call0(fn, self) { return reflectApply(fn, self, []); }
 function call1(fn, self, a) { return reflectApply(fn, self, [a]); }
 function call2(fn, self, a, b) { return reflectApply(fn, self, [a, b]); }
 function call3(fn, self, a, b, c) { return reflectApply(fn, self, [a, b, c]); }
 function callN(fn, self, args) { return reflectApply(fn, self, args); }
 function toStr(value) { return StringCtor(value); }
 function descriptor(proto, name) {
    if (!proto) return null;
    try { return call2(getOwnPropertyDescriptor, ObjectCtor, proto, name); }
    catch (e) { return null; }
 }
 function findProperty(obj, name) {
    var current = obj;
    for (var i = 0; i < 12 && current; i++) {
        var d = descriptor(current, name);
        if (d) return { owner: current, d: d };
        try { current = call1(getPrototypeOf, ObjectCtor, current); }
        catch (e) { return null; }
    }
    return null;
 }
 function descriptorGetter(proto, name) {
    var p = findProperty(proto, name);
    return p && typeof p.d.get === 'function' ? p.d.get : null;
 }
 function fetchMethod(proto, name) {
    var p = findProperty(proto, name);
    return p && typeof p.d.value === 'function' ? p.d.value : null;
 }
 function readGetter(getter, obj) {
    if (!getter) return undefined;
    try { return call0(getter, obj); } catch (e) { return undefined; }
 }
 function lower(value) { return call0(strLower, toStr(value)); }
 function split(value, sep) { return call2(strSplit, toStr(value), sep); }
 function indexOf(value, needle) { return call1(strIndexOf, toStr(value), needle); }
 function substring(value, start, end) { return call3(strSubstring, toStr(value), start, end); }
 function contains(value, needle) { return indexOf(value, needle) >= 0; }
 function trimValue(value) { return call0(strTrim, toStr(value)); }
 function isLowerHex(value, length) {
    if (typeof value !== 'string' || value.length !== length) return false;
    for (var i = 0; i < length; i++) {
        var c = call1(strCharCodeAt, value, i);
        if (!((c >= 48 && c <= 57) || (c >= 97 && c <= 102))) return false;
    }
    return true;
 }
 var qsa = DOC.querySelectorAll;
 var getCS = WINDOW.getComputedStyle;
 var getPV = WINDOW.CSSStyleDeclaration && descriptorGetter(WINDOW.CSSStyleDeclaration.prototype, 'getPropertyValue');
 var getAttr = WINDOW.Element && fetchMethod(WINDOW.Element.prototype, 'getAttribute');
 var hasAttr = WINDOW.Element && fetchMethod(WINDOW.Element.prototype, 'hasAttribute');
 var nodeListItem = WINDOW.NodeList && fetchMethod(WINDOW.NodeList.prototype, 'item');
 var addEL = WINDOW.EventTarget && fetchMethod(WINDOW.EventTarget.prototype, 'addEventListener');
 var tagNameGetter = WINDOW.Element ? descriptorGetter(WINDOW.Element.prototype, 'tagName') : null;
 var shadowRootGetter = WINDOW.Element ? descriptorGetter(WINDOW.Element.prototype, 'shadowRoot') : null;
 var attributesGetter = WINDOW.Element ? descriptorGetter(WINDOW.Element.prototype, 'attributes') : null;
 var imgCompleteGetter = WINDOW.HTMLImageElement ?
    descriptorGetter(WINDOW.HTMLImageElement.prototype, 'complete') : null;
 var imgNaturalWidthGetter = WINDOW.HTMLImageElement ?
    descriptorGetter(WINDOW.HTMLImageElement.prototype, 'naturalWidth') : null;
 var contentEditableGetter = WINDOW.HTMLElement ?
    descriptorGetter(WINDOW.HTMLElement.prototype, 'isContentEditable') : null;
 var documentGetAnimations = DOC.getAnimations;
 var adoptedDesc = findProperty(DOC, 'adoptedStyleSheets');
 var fontSizeStatusGetter = WINDOW.FontFaceSet ?
    descriptorGetter(WINDOW.FontFaceSet.prototype, 'status') : null;
 var namedNodeMapLengthGetter = WINDOW.NamedNodeMap ?
    descriptorGetter(WINDOW.NamedNodeMap.prototype, 'length') : null;
 var namedNodeMapItem = WINDOW.NamedNodeMap && fetchMethod(WINDOW.NamedNodeMap.prototype, 'item');
 var attrNameGetter = WINDOW.Attr ? descriptorGetter(WINDOW.Attr.prototype, 'name') : null;
 function randomToken() {
    var bytes = null;
    var ok = false;
    try {
        if (WINDOW.Uint8Array) {
            bytes = new WINDOW.Uint8Array(16);
            var c = WINDOW.crypto || WINDOW.msCrypto;
            if (c && typeof c.getRandomValues === 'function') {
                call1(c.getRandomValues, c, bytes);
                ok = true;
            }
        }
    } catch (e) {}
    if (!ok) {
        bytes = [];
        for (var i = 0; i < 16; i++) bytes[i] = (Math.random() * 256) | 0;
    }
    var hex = '0123456789abcdef';
    var out = '';
    for (var j = 0; j < 16; j++) {
        var b = bytes[j] & 255;
        out += hex[b >> 4] + hex[b & 15];
    }
    return out;
 }
 function send4(code) {
    try { post(stringify(['rw', SECRET, TOKEN, code])); }
    catch (e) { degraded = 3; result = 3; }
 }
 function send5(code, nonce) {
    try { post(stringify(['rw', SECRET, TOKEN, code, nonce])); }
    catch (e) { degraded = 3; result = 3; }
 }
 function fail(code) {
    if (degraded) return;
    degraded = code;
    result = code;
    if (loaded) {
        send4(code);
        if (challenge && answered !== challenge) {
            answered = challenge;
            send5(code, challenge);
        }
    }
    if (observer && disconnectMO) {
        try { call0(disconnectMO, observer); } catch (e) {}
    }
 }
 function listen(target, type, opts) {
    if (!target || !addEL) { fail(3); return; }
    try {
        call3(addEL, target, type, function() {
            if (finished) fail(2);
        }, opts);
    } catch (e) { fail(3); }
 }
 function wrapMethod(proto, name, code) {
    if (!proto) return;
    var p = findProperty(proto, name);
    if (!p) return;
    var d = p.d;
    if (!d.configurable || typeof d.value !== 'function') { fail(3); return; }
    var orig = d.value;
    try {
        call3(defineProperty, ObjectCtor, p.owner, name, {
            value: function() {
                try { return callN(orig, this, arguments); }
                finally { fail(code); }
            },
            writable: false,
            enumerable: d.enumerable,
            configurable: false
        });
    } catch (e) { fail(3); }
 }
 function wrapSetter(proto, name, code) {
    if (!proto) return;
    var p = findProperty(proto, name);
    if (!p) return;
    var d = p.d;
    if (typeof d.set !== 'function') return;
    if (!d.configurable) { fail(3); return; }
    var setter = d.set;
    try {
        call3(defineProperty, ObjectCtor, p.owner, name, {
            get: d.get,
            set: function(v) { call1(setter, this, v); fail(code || 2); },
            enumerable: d.enumerable,
            configurable: false
        });
    } catch (e) { fail(3); }
 }
 function wrapConstructor(name, code) {
    try {
        var p = findProperty(WINDOW, name);
        if (!p) return;
        var Orig = p.d.value;
        if (typeof Orig !== 'function' || typeof ProxyCtor !== 'function' ||
            typeof constructFn !== 'function') { fail(3); return; }
        if (!p.d.configurable) { fail(3); return; }
        var Wrapped = new ProxyCtor(Orig, {
            construct: function(target, args, newTarget) {
                fail(code);
                return call3(constructFn, ReflectCtor, target, args,
                    newTarget === Wrapped ? target : newTarget);
            }
        });
        call3(defineProperty, ObjectCtor, p.owner, name, {
            value: Wrapped,
            writable: false,
            enumerable: p.d.enumerable,
            configurable: false
        });
    } catch (e) { fail(3); }
 }
 function wrapStaticMethod(obj, name, code) {
    if (!obj) return;
    var p = findProperty(obj, name);
    if (!p) return;
    var d = p.d;
    if (!d.configurable || typeof d.value !== 'function') { fail(3); return; }
    var orig = d.value;
    try {
        call3(defineProperty, ObjectCtor, p.owner, name, {
            value: function() {
                try { return callN(orig, this, arguments); }
                finally { fail(code); }
            },
            writable: false,
            enumerable: d.enumerable,
            configurable: false
        });
    } catch (e) { fail(3); }
 }
 function installApiGuards() {
    if (typeof getOwnPropertyNames !== 'function' || typeof defineProperty !== 'function' ||
        typeof getOwnPropertyDescriptor !== 'function') { fail(3); return; }
    var styleDecl = WINDOW.CSSStyleDeclaration && WINDOW.CSSStyleDeclaration.prototype;
    if (styleDecl) {
        wrapMethod(styleDecl, 'setProperty', 2);
        wrapMethod(styleDecl, 'removeProperty', 2);
        wrapSetter(styleDecl, 'cssText', 2);
        var names = null;
        try { names = call1(getOwnPropertyNames, ObjectCtor, styleDecl); }
        catch (e) { fail(3); }
        if (names) {
            for (var i = 0; i < names.length; i++) {
                var n = names[i];
                if (n === 'cssText') continue;
                wrapSetter(styleDecl, n, 2);
            }
        }
    }
    var sheet = WINDOW.CSSStyleSheet && WINDOW.CSSStyleSheet.prototype;
    wrapMethod(sheet, 'insertRule', 2);
    wrapMethod(sheet, 'deleteRule', 2);
    wrapMethod(sheet, 'replace', 2);
    wrapMethod(sheet, 'replaceSync', 2);
    wrapMethod(sheet, 'addRule', 2);
    wrapMethod(sheet, 'removeRule', 2);
    wrapSetter(sheet, 'disabled', 2);
    var grouping = WINDOW.CSSGroupingRule && WINDOW.CSSGroupingRule.prototype;
    wrapMethod(grouping, 'insertRule', 2);
    wrapMethod(grouping, 'deleteRule', 2);
    var rule = WINDOW.CSSRule && WINDOW.CSSRule.prototype;
    wrapSetter(rule, 'cssText', 2);
    wrapSetter(WINDOW.CSSStyleRule && WINDOW.CSSStyleRule.prototype, 'selectorText', 2);
    wrapSetter(WINDOW.CSSKeyframeRule && WINDOW.CSSKeyframeRule.prototype, 'keyText', 2);
    wrapSetter(WINDOW.CSSKeyframesRule && WINDOW.CSSKeyframesRule.prototype, 'name', 2);
    wrapMethod(WINDOW.CSSKeyframesRule && WINDOW.CSSKeyframesRule.prototype, 'appendRule', 2);
    wrapMethod(WINDOW.CSSKeyframesRule && WINDOW.CSSKeyframesRule.prototype, 'deleteRule', 2);
    var mediaList = WINDOW.MediaList && WINDOW.MediaList.prototype;
    wrapMethod(mediaList, 'appendMedium', 2);
    wrapMethod(mediaList, 'deleteMedium', 2);
    var styleMap = WINDOW.StylePropertyMap && WINDOW.StylePropertyMap.prototype;
    wrapMethod(styleMap, 'set', 2);
    wrapMethod(styleMap, 'append', 2);
    wrapMethod(styleMap, 'delete', 2);
    wrapMethod(styleMap, 'clear', 2);
    wrapSetter(DOC, 'adoptedStyleSheets', 2);
    wrapSetter(DOC, 'designMode', 3);
    wrapMethod(DOC, 'open', 2);
    wrapMethod(DOC, 'close', 2);
    wrapMethod(DOC, 'write', 2);
    wrapMethod(DOC, 'writeln', 2);
    wrapMethod(DOC, 'execCommand', 2);
    wrapMethod(DOC, 'startViewTransition', 3);
    var history = WINDOW.History && WINDOW.History.prototype;
    wrapMethod(history, 'pushState', 2);
    wrapMethod(history, 'replaceState', 2);
    wrapMethod(history, 'back', 2);
    wrapMethod(history, 'forward', 2);
    wrapMethod(history, 'go', 2);
    var element = WINDOW.Element && WINDOW.Element.prototype;
    wrapMethod(element, 'attachShadow', 3);
    wrapMethod(element, 'animate', 2);
    wrapMethod(element, 'requestFullscreen', 3);
    wrapMethod(element, 'webkitRequestFullscreen', 3);
    var htmlElement = WINDOW.HTMLElement && WINDOW.HTMLElement.prototype;
    wrapMethod(htmlElement, 'showPopover', 2);
    wrapMethod(htmlElement, 'hidePopover', 2);
    wrapMethod(htmlElement, 'togglePopover', 2);
    wrapMethod(WINDOW.HTMLCanvasElement && WINDOW.HTMLCanvasElement.prototype, 'getContext', 3);
    wrapMethod(WINDOW.HTMLCanvasElement && WINDOW.HTMLCanvasElement.prototype,
        'transferControlToOffscreen', 3);
    wrapMethod(WINDOW.OffscreenCanvas && WINDOW.OffscreenCanvas.prototype, 'getContext', 3);
    wrapConstructor('OffscreenCanvas', 3);
    wrapMethod(WINDOW.HTMLMediaElement && WINDOW.HTMLMediaElement.prototype, 'play', 3);
    wrapMethod(WINDOW.HTMLVideoElement && WINDOW.HTMLVideoElement.prototype,
        'requestPictureInPicture', 3);
    wrapConstructor('Animation', 2);
    wrapConstructor('KeyframeEffect', 2);
    wrapConstructor('FontFace', 3);
    wrapMethod(WINDOW.FontFace && WINDOW.FontFace.prototype, 'load', 3);
    var fontSet = WINDOW.FontFaceSet && WINDOW.FontFaceSet.prototype;
    wrapMethod(fontSet, 'add', 3);
    wrapMethod(fontSet, 'delete', 3);
    wrapMethod(fontSet, 'clear', 3);
    wrapMethod(fontSet, 'load', 3);
    if (WINDOW.CSS) {
        wrapStaticMethod(WINDOW.CSS, 'registerProperty', 2);
        if (WINDOW.CSS.paintWorklet) wrapStaticMethod(WINDOW.CSS.paintWorklet, 'addModule', 3);
    }
 }
 function staticImageUrl(raw) {
    if (!raw) return false;
    var trimmed = trimValue(lower(raw));
    if (trimmed.length >= 2) {
        var first = substring(trimmed, 0, 1);
        if ((first === '"' || first === "'") &&
            substring(trimmed, trimmed.length - 1, trimmed.length) === first) {
            trimmed = trimValue(substring(trimmed, 1, trimmed.length - 1));
        }
    }
    if (trimmed.length === 0) return false;
    if (contains(trimmed, 'data:') || contains(trimmed, 'blob:') ||
        contains(trimmed, 'javascript:')) return false;
    var clean = split(split(trimmed, '#')[0], '?')[0];
    var exts = ['.png', '.jpg', '.jpeg', '.bmp', '.ico'];
    for (var i = 0; i < exts.length; i++) {
        var e = exts[i];
        if (clean.length > e.length &&
            substring(clean, clean.length - e.length) === e) return true;
    }
    return false;
 }
 function hasPositiveTime(raw) {
    var parts = split(raw || '0s', ',');
    for (var i = 0; i < parts.length; i++) {
        var t = trimValue(parts[i]);
        if (t === '0s' || t === '0ms') continue;
        var num = t;
        if (t.length > 2 && substring(t, t.length - 2) === 'ms') {
            num = substring(t, 0, t.length - 2);
        } else if (t.length > 1 && substring(t, t.length - 1) === 's') {
            num = substring(t, 0, t.length - 1);
        } else {
            return true;
        }
        var value = parseFloatFn(num);
        if (!(value === 0)) return true;
    }
    return false;
 }
 function staticCssValue(raw, allowNone) {
    if (!raw) return true;
    var v = lower(raw);
    if (v === 'none' || v === 'initial' || v === 'inherit' ||
        (v === 'unset' && allowNone)) return true;
    if (contains(v, 'image-set') || contains(v, 'cross-fade') ||
        contains(v, 'element(') || contains(v, 'paint(')) return false;
    if (contains(v, 'url(')) {
        var idx = 0;
        while (true) {
            var start = indexOf(substring(v, idx), 'url(');
            if (start < 0) break;
            start += idx;
            var end = indexOf(substring(v, start + 4), ')');
            if (end < 0) return false;
            end += start + 4;
            if (!staticImageUrl(substring(v, start + 4, end))) return false;
            idx = end + 1;
        }
        return true;
    }
    if (contains(v, 'gradient(')) return true;
    if (allowNone) return true;
    return false;
 }
 function styleStatic(cs, pseudo) {
    if (!cs) return false;
    try {
        var anim = lower(call1(getPV, cs, 'animation-name'));
        var animDur = lower(call1(getPV, cs, 'animation-duration'));
        var trans = lower(call1(getPV, cs, 'transition-duration'));
        if (anim && anim !== 'none') return false;
        if (hasPositiveTime(animDur)) return false;
        if (hasPositiveTime(trans)) return false;
        if (!staticCssValue(call1(getPV, cs, 'background-image'), false)) return false;
        if (!staticCssValue(call1(getPV, cs, 'border-image-source'), false)) return false;
        if (!staticCssValue(call1(getPV, cs, 'list-style-image'), false)) return false;
        if (!staticCssValue(call1(getPV, cs, 'mask-image'), false)) return false;
        if (!staticCssValue(call1(getPV, cs, '-webkit-mask-image'), false)) return false;
        if (!staticCssValue(call1(getPV, cs, 'cursor'), true)) return false;
        if (pseudo) {
            var content = lower(call1(getPV, cs, 'content') || 'none');
            if (contains(content, 'url(') && !staticCssValue(content, false)) return false;
        }
        var filter = lower(call1(getPV, cs, 'filter'));
        if (contains(filter, 'url(')) return false;
        var backdrop = lower(call1(getPV, cs, 'backdrop-filter'));
        if (contains(backdrop, 'url(')) return false;
        var clip = lower(call1(getPV, cs, 'clip-path'));
        if (contains(clip, 'url(')) return false;
        var shape = lower(call1(getPV, cs, 'shape-outside'));
        if (contains(shape, 'url(')) return false;
        return true;
    } catch (e) { return false; }
 }
 function classify() {
    try {
        if (!DOC.documentElement) return 'unsupported';
        if (!qsa || !getCS || !getPV || !nodeListItem || !getAttr || !hasAttr ||
            !tagNameGetter || !attributesGetter || !namedNodeMapLengthGetter ||
            !namedNodeMapItem || !attrNameGetter) return 'unsupported';
        var nodes = call1(qsa, DOC, '*');
        var count = nodes ? nodes.length : -1;
        if (count < 0 || count > maxNodes) return 'unsupported';
        var fonts = DOC.fonts;
        if (fonts) {
            if (!fontSizeStatusGetter) return 'unsupported';
            var fs = readGetter(fontSizeStatusGetter, fonts);
            if (fs !== 'loaded') return 'unsupported';
        }
        if (adoptedDesc) {
            if (typeof adoptedDesc.get !== 'function') return 'unsupported';
            var adopted = readGetter(adoptedDesc.get, DOC);
            if (adopted === undefined) return 'unsupported';
            if (adopted && adopted.length > 0) return 'unsupported';
        }
        if (!documentGetAnimations) return 'unsupported';
        var anims = call0(documentGetAnimations, DOC);
        if (!anims || anims.length > 0) return 'unsupported';
        var totalAttrs = 0;
        for (var i = 0; i < count; i++) {
            var el = call1(nodeListItem, nodes, i);
            if (!el) return 'unsupported';
            var attrs = readGetter(attributesGetter, el);
            if (!attrs) return 'unsupported';
            var attrCount = readGetter(namedNodeMapLengthGetter, attrs);
            if (typeof attrCount !== 'number') return 'unsupported';
            totalAttrs += attrCount;
            if (totalAttrs > maxAttributes) return 'unsupported';
            for (var ai = 0; ai < attrCount; ai++) {
                var attr = call1(namedNodeMapItem, attrs, ai);
                if (!attr) return 'unsupported';
                var attrName = lower(readGetter(attrNameGetter, attr) || '');
                if (!attrName) return 'unsupported';
                if (substring(attrName, 0, 2) === 'on') return 'unsupported';
                if (attrName === 'popover') return 'unsupported';
            }
            var tag = lower(readGetter(tagNameGetter, el) || '');
            if (badTags[tag]) return 'unsupported';
            if (contentEditableGetter && readGetter(contentEditableGetter, el) === true) {
                return 'unsupported';
            }
            if (call2(hasAttr, el, 'contenteditable')) return 'unsupported';
            if (shadowRootGetter && readGetter(shadowRootGetter, el)) return 'unsupported';
            if (tag === 'img') {
                if (!imgCompleteGetter || !imgNaturalWidthGetter) return 'unsupported';
                if (readGetter(imgCompleteGetter, el) !== true) return 'unsupported';
                if (!(readGetter(imgNaturalWidthGetter, el) > 0)) return 'unsupported';
                if (!staticImageUrl(call2(getAttr, el, 'src'))) return 'unsupported';
                if (call2(hasAttr, el, 'srcset') || call2(hasAttr, el, 'sizes')) {
                    return 'unsupported';
                }
            }
            var cs = call2(getCS, WINDOW, el, null);
            if (!styleStatic(cs, false)) return 'unsupported';
            if (!styleStatic(call2(getCS, WINDOW, el, '::before'), true)) return 'unsupported';
            if (!styleStatic(call2(getCS, WINDOW, el, '::after'), true)) return 'unsupported';
            if (!styleStatic(call2(getCS, WINDOW, el, '::marker'), true)) return 'unsupported';
        }
        return 'ok';
    } catch (e) { return 'unsupported'; }
 }
 function onNativeMessage(ev) {
    try {
        var data = ev && ev.data;
        if (typeof data !== 'string' || data.length !== 36 ||
            substring(data, 0, 4) !== 'rwc:') return;
        var nonce = substring(data, 4, 36);
        if (!isLowerHex(nonce, 32)) return;
        if (!loaded || !result || answered === nonce) return;
        challenge = nonce;
        answered = nonce;
        send5(result, nonce);
    } catch (e) {
        if (loaded) fail(3);
    }
 }
 function onLoad() {
    if (finished) return;
    if (observer && takeMO) {
        try { call0(takeMO, observer); }
        catch (e) { if (!degraded) { degraded = 3; result = 3; } }
    }
    finished = true;
    loaded = true;
    challenge = null;
    answered = null;
    if (degraded) result = degraded;
    else result = classify() === 'ok' ? 1 : 3;
    if (result === 1) send4(0);
    else send4(result);
 }
 function watchDom() {
    if (!MO) { fail(3); return; }
    try {
        observeMO = fetchMethod(MO.prototype, 'observe');
        takeMO = fetchMethod(MO.prototype, 'takeRecords');
        disconnectMO = fetchMethod(MO.prototype, 'disconnect');
        if (!observeMO || !takeMO || !disconnectMO) { fail(3); return; }
        observer = new MO(function(records) {
            if (!finished || !records || records.length === 0) return;
            fail(2);
        });
        call2(observeMO, observer, DOC, {
            subtree: true,
            childList: true,
            attributes: true,
            characterData: true
        });
    } catch (e) { fail(3); }
 }
 function installListeners() {
    if (!addEL) { fail(3); return; }
    listen(WINDOW, 'resize');
    listen(WINDOW, 'scroll');
    listen(WINDOW, 'popstate');
    listen(WINDOW, 'hashchange');
    listen(WINDOW, 'pageshow', true);
    listen(WINDOW, 'pagehide');
    listen(DOC, 'scroll');
    listen(DOC, 'visibilitychange');
    listen(DOC, 'selectionchange');
    listen(DOC, 'pointerover');
    listen(DOC, 'pointerout');
    listen(DOC, 'pointerdown');
    listen(DOC, 'pointerup');
    listen(DOC, 'pointercancel');
    listen(DOC, 'mousedown');
    listen(DOC, 'mouseup');
    listen(DOC, 'touchstart');
    listen(DOC, 'touchend');
    listen(DOC, 'touchcancel');
    listen(DOC, 'keydown');
    listen(DOC, 'keyup');
    listen(DOC, 'wheel');
    listen(DOC, 'click');
    listen(DOC, 'focusin');
    listen(DOC, 'focusout');
    listen(DOC, 'input');
    listen(DOC, 'change');
    listen(DOC, 'submit');
    listen(DOC, 'reset');
    listen(DOC, 'animationstart');
    listen(DOC, 'animationiteration');
    listen(DOC, 'transitionrun');
    listen(DOC, 'transitionend');
    listen(DOC, 'error');
    var vv = WINDOW.visualViewport;
    if (vv) {
        listen(vv, 'resize');
        listen(vv, 'scroll');
    }
    var fonts = DOC.fonts;
    if (fonts) {
        listen(fonts, 'loading');
        listen(fonts, 'loadingdone');
        listen(fonts, 'loadingerror');
    }
 }
 try { installApiGuards(); } catch (e) { fail(3); }
 try { watchDom(); } catch (e) { fail(3); }
 try { installListeners(); } catch (e) { fail(3); }
 try { native.onmessage = onNativeMessage; } catch (e) { fail(3); }
 try {
    if (DOC.readyState === 'complete') onLoad();
    else call3(addEL, WINDOW, 'load', onLoad, true);
 } catch (e) {
    fail(3);
    if (!loaded) {
        loaded = true;
        finished = true;
        result = 3;
        send4(3);
    }
 }
})();"""
}
