// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import org.json.JSONArray
import kotlin.math.max

internal enum class RemoteMode { TOOLBAR, LINKS, POINTER }

internal class RemotePage(private val activity: MainActivity) {
    private var x = .50f
    private var y = .47f
    private var lastMovement = 0L
    private var linkCommand = 0L
    private var mediaCommand = 0L
    private var pointerPress: PointerPress? = null

    private data class PointerPress(val web: WebView, val revision: Long, val downTime: Long)

    fun cancelLinkAction() {
        linkCommand++
        pointerPress = null
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val cursor = object : View(activity) {
        init {
            visibility = GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        override fun onDraw(canvas: Canvas) {
            val tx = width * x
            val ty = height * y
            val radius = activity.dp(8).toFloat()
            paint.color = Color.BLACK
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = activity.dp(5).toFloat()
            canvas.drawCircle(tx, ty, radius, paint)
            paint.color = Color.WHITE
            paint.strokeWidth = activity.dp(2).toFloat()
            canvas.drawCircle(tx, ty, radius, paint)
            paint.style = Paint.Style.FILL
            paint.color = Colours.sky
            canvas.drawCircle(tx, ty, activity.dp(2).toFloat(), paint)
        }
    }

    fun initialLinkFocus(web: WebView) {
        cancelLinkAction()
        web.evaluateJavascript("${PAGE_FUNCTION}(0,0,false)", null)
    }

    fun dispatch(event: KeyEvent, mode: RemoteMode): Boolean {
        val web = activity.active.view ?: return false
        val code = event.keyCode
        val click = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_NUMPAD_ENTER
        val direction = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1 to 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1 to 0
            KeyEvent.KEYCODE_DPAD_UP -> 0 to -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 0 to 1
            else -> null
        }
        if (!click && direction == null) return false
        if (click && mode == RemoteMode.POINTER) {
            pointerClick(web, event)
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (click) {
            if (event.repeatCount != 0) return true
            val tab = activity.active
            val revision = tab.navigationRevision
            val command = ++linkCommand
            val sentAt = SystemClock.uptimeMillis()
            web.evaluateJavascript("${PAGE_FUNCTION}(0,0,true)") { raw ->
                if (command != linkCommand || tab.navigationRevision != revision ||
                    !activity.canDispatchRemote(tab, web, RemoteMode.LINKS) || SystemClock.uptimeMillis() - sentAt > 800L) {
                    return@evaluateJavascript
                }
                val point = runCatching { JSONArray(raw) }.getOrNull()
                if (point == null) {
                    activity.message(Str.t(R.string.no_selectable_control_here_press_back))
                    return@evaluateJavascript
                }
                val tapX = point.optDouble(0)
                val tapY = point.optDouble(1)
                if (tapX in 0.0..1.0 && tapY in 0.0..1.0) {
                    tap(web, (tapX * web.width).toFloat(), (tapY * web.height).toFloat())
                }
            }
            return true
        }
        val (dx, dy) = direction ?: return false
        val now = SystemClock.uptimeMillis()
        if (event.repeatCount > 0 && now - lastMovement < 48L) return true
        lastMovement = now
        cancelLinkAction()
        if (mode == RemoteMode.POINTER) {
            val step = activity.dp(if (event.repeatCount > 2) 38 else 19).toFloat()
            val nextX = x + dx * step / max(web.width, 1)
            val nextY = y + dy * step / max(web.height, 1)
            if (nextX !in .035f..0.965f || nextY !in .05f..0.95f) {
                web.evaluateJavascript("window.scrollBy(${dx * 135},${dy * 135})", null)
            }
            x = nextX.coerceIn(.035f, .965f)
            y = nextY.coerceIn(.05f, .95f)
            cursor.invalidate()
        } else web.evaluateJavascript("${PAGE_FUNCTION}($dx,$dy,false)", null)
        return true
    }

    fun leavePage(web: WebView?) {
        cancelLinkAction()
        web?.evaluateJavascript(
            "(function(){const s=window.__torusSpatial;if(s){if(s.guard)s.guard();if(s.editing){s.editing.blur();s.editing=null;}}})()", null
        )
    }

    private fun pointerClick(web: WebView, event: KeyEvent) {
        val tab = activity.active
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) {
                cancelLinkAction()
                pointerPress = PointerPress(web, tab.navigationRevision, event.downTime)
            }
            return
        }
        val press = pointerPress ?: return
        pointerPress = null
        if (event.action != KeyEvent.ACTION_UP || event.isCanceled || press.web !== web ||
            press.downTime != event.downTime || press.revision != tab.navigationRevision ||
            !activity.canDispatchRemote(tab, web, RemoteMode.POINTER)) return
        if (event.eventTime - press.downTime < ViewConfiguration.getLongPressTimeout()) {
            tap(web, web.width * x, web.height * y)
            return
        }
        val command = ++linkCommand
        web.evaluateJavascript("${LINK_FUNCTION}(0,0,false,[$x,$y])") { raw ->
            if (command != linkCommand || tab.navigationRevision != press.revision ||
                !activity.canDispatchRemote(tab, web, RemoteMode.POINTER)) return@evaluateJavascript
            val address = runCatching { JSONArray("[$raw]").optString(0) }.getOrNull()?.let(Address::validated)
            if (address != null) activity.linkMenu(address) else activity.message(Str.t(R.string.point_to_a_web_link_and))
        }
    }

    private fun tap(web: WebView, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        for (type in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val action = MotionEvent.obtain(now, SystemClock.uptimeMillis(), type, x, y, 0)
            try { web.dispatchTouchEvent(action) } finally { action.recycle() }
        }
    }

    fun isMediaKey(code: Int) = code in MEDIA_KEYS
    fun media(code: Int, unhandled: () -> Unit): Boolean {
        val tab = activity.active
        val web = tab.view ?: return false
        val command = MEDIA_KEYS[code] ?: return false
        val id = ++mediaCommand
        val revision = tab.navigationRevision
        val deadline = SystemClock.uptimeMillis() + 5_000L
        fun stillCurrent() = mediaCommand == id && activity.isTabVisible(tab) &&
            tab.view === web && tab.navigationRevision == revision
        fun receive(result: String?) {
            if (!stillCurrent()) return
            when (result) {
                "true" -> Unit
                "\"pending\"" -> if (SystemClock.uptimeMillis() < deadline) {
                    web.postDelayed({
                        if (stillCurrent()) web.evaluateJavascript(
                            "window.__torusMediaResult ? window.__torusMediaResult($id) : false", ::receive
                        )
                    }, 110L)
                } else unhandled()
                else -> unhandled()
            }
        }
        web.evaluateJavascript("${VIDEO_FUNCTION}('$command',$id)", ::receive)
        return true
    }

    companion object {
        private val MEDIA_KEYS = mapOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "toggle",
            KeyEvent.KEYCODE_MEDIA_PLAY to "play",
            KeyEvent.KEYCODE_MEDIA_PAUSE to "pause",
            KeyEvent.KEYCODE_MEDIA_STOP to "pause",
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to "ahead",
            KeyEvent.KEYCODE_MEDIA_REWIND to "back",
            KeyEvent.KEYCODE_MEDIA_NEXT to "ahead",
            KeyEvent.KEYCODE_MEDIA_PREVIOUS to "back"
        )
        private const val MEDIA_SCAN = """function mediaElements(root,visit,depth){
            if(depth>16)return;
            for(const element of root.querySelectorAll('*')){
                if(element.tagName==='VIDEO'||element.tagName==='AUDIO')visit(element);
                if(element.shadowRoot)mediaElements(element.shadowRoot,visit,depth+1);
                if(element.tagName==='IFRAME'){
                    try{if(element.contentDocument)mediaElements(element.contentDocument,visit,depth+1)}catch(ignored){}
                }
            }
        }"""
        const val PAUSE = """(function(){
            ${MEDIA_SCAN}
            mediaElements(document,e=>e.pause(),0);
        })()"""
        private val VIDEO_FUNCTION = """(function(command,id){
            ${MEDIA_SCAN}
            const all=[];
            mediaElements(document,e=>all.push(e),0);
            const player=all.sort((a,b)=>(+!b.paused*1e9+b.clientWidth*b.clientHeight)-(+!a.paused*1e9+a.clientWidth*a.clientHeight))[0];
            if(!player)return false;
            try {
                if(command==='play'||(command==='toggle'&&player.paused)){
                    const result=player.play();
                    if(!result||typeof result.then!=='function')return true;
                    const entry={id,result:'pending'};
                    window.__torusMediaResult=token=>token===entry.id?entry.result:false;
                    Promise.resolve(result).then(()=>{entry.result=true;},()=>{entry.result=false;});
                    return 'pending';
                }
                if(command==='pause'||command==='toggle')player.pause();
                if(command==='ahead'||command==='back'){
                    const ranges=player.seekable, ahead=command==='ahead';
                    if(!ranges.length)return false;
                    const target=player.currentTime+(ahead?10:-10);
                    let seek=ahead?ranges.end(ranges.length-1):ranges.start(0);
                    for(let i=0;i<ranges.length;i++){
                        const j=ahead?i:ranges.length-1-i;
                        const start=ranges.start(j), end=ranges.end(j);
                        if(ahead?target<=end:target>=start){
                            seek=Math.max(start,Math.min(end,target));break;
                        }
                    }
                    player.currentTime=seek;
                }
                return true;
            }catch(ignored){return false;}
        })"""
        private val LINK_FUNCTION = """(function(dx,dy,activate,contextPoint){
  const selector='a[href],button,input:not([type=hidden]),select,textarea,summary,[contenteditable=""],[contenteditable=true i],[contenteditable=plaintext-only i],[role=button],[role=link],[tabindex]:not([tabindex="-1"])';
  const state=window.__torusSpatial||(window.__torusSpatial={});
  if(!activate&&state.guard)state.guard();
  const vw=window.visualViewport;
  const left=vw?vw.offsetLeft:0, top=vw?vw.offsetTop:0;
  const width=vw?vw.width:innerWidth, height=vw?vw.height:innerHeight;
  const textField=e=>e&&(e.isContentEditable||e.tagName==='TEXTAREA'||(e.tagName==='INPUT'&&
    !['button','checkbox','radio','submit','reset','file','range','image','color','date','time'].includes(e.type)));
  const onScreen=(x,y)=>x>=left&&x<left+width&&y>=top&&y<top+height;
  const embedded=frame=>{try{return frame.contentDocument}catch(ignored){return null}};
  const composedParent=e=>e.assignedSlot||e.parentElement||e.getRootNode().host;
  const contains=(parent,node)=>{
    for(let e=node;e&&e.nodeType===1;e=composedParent(e))if(e===parent)return true;
    return false;
  };
  const visualParent=e=>composedParent(e)||e.ownerDocument.defaultView.frameElement;
  const styleFor=e=>e.ownerDocument.defaultView.getComputedStyle(e);
  const blocked=e=>{
    if(e.matches(':disabled')||styleFor(e).visibility!=='visible')return true;
    for(let node=e;node;node=visualParent(node)){
      if(node.matches('[inert],[hidden],[aria-hidden=true],[aria-disabled=true]')||
        Number(styleFor(node).opacity)===0)return true;
    }
    return false;
  };
  function frameGeometry(frame){
    const rect=frame.getBoundingClientRect();
    if(!rect.width||!rect.height||!frame.offsetWidth||!frame.offsetHeight)return null;
    for(let node=frame;node;node=composedParent(node)){
      const style=styleFor(node);
      const transform=style.transform;
      if(transform&&transform!=='none'){
        const m=transform.match(/^matrix\(([^)]+)\)$/);
        if(!m)return null;
        const [a,b,c,d]=m[1].split(',').map(Number);
        if(a<=0||d<=0||b!==0||c!==0)return null;
      }
      if(style.rotate&&style.rotate!=='none')return null;
      if(style.scale&&style.scale!=='none'&&style.scale.split(' ').some(value=>!(parseFloat(value)>0)))return null;
    }
    const sx=rect.width/frame.offsetWidth,sy=rect.height/frame.offsetHeight;
    const style=styleFor(frame);
    const pl=parseFloat(style.paddingLeft)||0,pr=parseFloat(style.paddingRight)||0;
    const pt=parseFloat(style.paddingTop)||0,pb=parseFloat(style.paddingBottom)||0;
    return {x:rect.left+(frame.clientLeft+pl)*sx,y:rect.top+(frame.clientTop+pt)*sy,sx,sy,
      width:frame.clientWidth-pl-pr,height:frame.clientHeight-pt-pb};
  }
  function focused(root){
    const e=root.activeElement;
    if(!e)return null;
    const inner=e.shadowRoot||(e.tagName==='IFRAME'?embedded(e):null);
    return inner?(focused(inner)||e):e;
  }
  function frameChain(doc){
    const chain=[];
    while(doc!==document){
      const frame=doc.defaultView&&doc.defaultView.frameElement;
      const geometry=frame&&frameGeometry(frame);
      if(!geometry)return null;
      chain.push(geometry);
      doc=frame.ownerDocument;
    }
    return chain;
  }
  function hit(root,x,y){
    let e=root.elementFromPoint(x,y);
    while(e&&e.shadowRoot&&typeof e.shadowRoot.elementFromPoint==='function'){
      const inner=e.shadowRoot.elementFromPoint(x,y);
      if(!inner||inner===e||!contains(e,inner))break;
      e=inner;
    }
    if(e&&e.tagName==='IFRAME'){
      const inner=embedded(e);
      const frame=inner&&frameGeometry(e);
      if(frame){
        const localX=(x-frame.x)/frame.sx,localY=(y-frame.y)/frame.sy;
        if(localX>=0&&localX<frame.width&&localY>=0&&localY<frame.height)return hit(inner,localX,localY);
      }
    }
    return e;
  }
  if(contextPoint){
    const target=hit(document,left+contextPoint[0]*width,top+contextPoint[1]*height);
    for(let node=target;node;node=composedParent(node)){
      if(node.matches('a[href],area[href]')&&!blocked(node))return new URL(node.getAttribute('href'),node.baseURI).href;
    }
    return null;
  }
  function clippedRects(e){
    const frames=frameChain(e.ownerDocument);
    if(!frames)return [];
    return Array.from(e.getClientRects(),r=>{
      let x0=r.left,y0=r.top,x1=r.right,y1=r.bottom;
      for(const frame of frames){
        x0=frame.x+Math.max(0,x0)*frame.sx;
        x1=frame.x+Math.min(frame.width,x1)*frame.sx;
        y0=frame.y+Math.max(0,y0)*frame.sy;
        y1=frame.y+Math.min(frame.height,y1)*frame.sy;
      }
      return [Math.max(left,x0),Math.max(top,y0),Math.min(left+width,x1),Math.min(top+height,y1)];
    }).filter(r=>r[2]>r[0]&&r[3]>r[1]);
  }
  function visiblePoint(e,rects){
    if(!e||!e.isConnected||blocked(e))return null;
    for(const [x0,y0,x1,y1] of rects||clippedRects(e)){
      const w=x1-x0,h=y1-y0;
      const insetX=Math.min(.5,w/2)/w,insetY=Math.min(.5,h/2)/h;
      const points=[[.5,.5],[.18,.5],[.82,.5],[.5,.18],[.5,.82],[.18,.18],[.82,.18],[.18,.82],[.82,.82],
        [insetX,.5],[1-insetX,.5],[.5,insetY],[.5,1-insetY],
        [insetX,insetY],[1-insetX,insetY],[insetX,1-insetY],[1-insetX,1-insetY]];
      for(const [a,b] of points){
        const x=x0+w*a,y=y0+h*b;
        if(onScreen(x,y)&&contains(e,hit(document,x,y)))return [x,y];
      }
    }
    return null;
  }
  function activation(e){
    const point=visiblePoint(e);
    if(!point)return null;
    if(textField(e))state.editing=e;
    if(state.guard)state.guard();
    const documents=[e.ownerDocument];
    for(let d=e.ownerDocument;d!==document;){
      const frame=d.defaultView&&d.defaultView.frameElement;
      if(!frame)break;
      d=frame.ownerDocument;
      documents.push(d);
    }
    const types=['pointerdown','touchstart','mousedown','click'];
    const clear=()=>{
      for(const doc of documents)for(const type of types)doc.removeEventListener(type,verify,true);
      if(state.guard===clear)state.guard=null;
    };
    const verify=event=>{
      const target=typeof event.composedPath==='function'?event.composedPath()[0]:event.target;
      if(!e.isConnected||blocked(e)||!contains(e,target)){
        event.preventDefault();
        event.stopImmediatePropagation();
      }
      if(event.type==='click')clear();
    };
    for(const doc of documents)for(const type of types)doc.addEventListener(type,verify,{capture:true,passive:false});
    state.guard=clear;
    setTimeout(clear,1000);
    return [(point[0]-left)/width,(point[1]-top)/height];
  }
  function scrollAt(e){
    for(let node=e;node;node=composedParent(node)){
      const style=node.ownerDocument.defaultView.getComputedStyle(node);
      const oldX=node.scrollLeft, oldY=node.scrollTop;
      if(dx&&/auto|scroll/.test(style.overflowX))node.scrollLeft+=dx*Math.max(40,node.clientWidth*.55);
      if(dy&&/auto|scroll/.test(style.overflowY))node.scrollTop+=dy*Math.max(40,node.clientHeight*.55);
      if(oldX!==node.scrollLeft||oldY!==node.scrollTop)return;
    }
    if(e&&e.ownerDocument!==document)e.ownerDocument.defaultView.scrollBy(dx*width*.35,dy*height*.35);
    else window.scrollBy(dx*width*.38,dy*height*.38);
  }
  function select(e){
    const previous=state.selected;
    if(previous&&previous!==e){
      previous.removeAttribute('data-torus-focus');
      if(previous.hasAttribute('data-torus-temporary-tab')){
        previous.removeAttribute('tabindex');
        previous.removeAttribute('data-torus-temporary-tab');
      }
    }
    const doc=e.ownerDocument;
    const root=e.getRootNode();
    let css=root.querySelector('#__torus_keyboard_focus');
    if(!css){
      css=doc.createElement('style');css.id='__torus_keyboard_focus';
      css.textContent='[data-torus-focus]{outline:3px solid #4b9eff!important;outline-offset:3px!important}';
      (root===doc?(doc.head||doc.documentElement):root).appendChild(css);
    }
    if(!e.hasAttribute('tabindex')&&e.tabIndex<0){
      e.setAttribute('tabindex','-1');e.setAttribute('data-torus-temporary-tab','');
    }
    e.setAttribute('data-torus-focus','');
    if(!textField(e))e.focus({preventScroll:true});
    else {
      const current=focused(document);
      if(current&&current!==e)current.blur();
    }
    state.selected=e;
  }
  function hangulType(code){
    if(code>=0x1100&&code<=0x115f||code>=0xa960&&code<=0xa97c)return 'L';
    if(code>=0x1160&&code<=0x11a7||code>=0xd7b0&&code<=0xd7c6)return 'V';
    if(code>=0x11a8&&code<=0x11ff||code>=0xd7cb&&code<=0xd7fb)return 'T';
    if(code>=0xac00&&code<=0xd7a3)return (code-0xac00)%28===0?'LV':'LVT';
    return '';
  }
  function graphemeBounds(value){
    const native=typeof Intl.Segmenter==='function'
      ?new Set(Array.from(new Intl.Segmenter(undefined,{granularity:'grapheme'}).segment(value),part=>part.index))
      :null;
    // Indic_Conjunct_Break ranges from Unicode 17.0. See the bundled Unicode licence.
    const indic=state.indicRanges||(state.indicRanges=[
      [0x915,0x939,0x958,0x95F,0x978,0x97F,0x995,0x9A8,0x9AA,0x9B0,0x9B2,0x9B2,0x9B6,0x9B9,0x9DC,0x9DD,0x9DF,0x9DF,
        0x9F0,0x9F1,0xA95,0xAA8,0xAAA,0xAB0,0xAB2,0xAB3,0xAB5,0xAB9,0xAF9,0xAF9,0xB15,0xB28,0xB2A,0xB30,0xB32,0xB33,
        0xB35,0xB39,0xB5C,0xB5D,0xB5F,0xB5F,0xB71,0xB71,0xC15,0xC28,0xC2A,0xC39,0xC58,0xC5A,0xD15,0xD3A,0x1000,0x102A,
        0x103F,0x103F,0x1050,0x1055,0x105A,0x105D,0x1061,0x1061,0x1065,0x1066,0x106E,0x1070,0x1075,0x1081,0x108E,0x108E,0x1780,0x17B3,
        0x1A20,0x1A54,0x1B0B,0x1B0C,0x1B13,0x1B33,0x1B45,0x1B4C,0x1B83,0x1BA0,0x1BAE,0x1BAF,0x1BBB,0x1BBD,0xA989,0xA98B,0xA98F,0xA9B2,
        0xA9E0,0xA9E4,0xA9E7,0xA9EF,0xA9FA,0xA9FE,0xAA60,0xAA6F,0xAA71,0xAA73,0xAA7A,0xAA7A,0xAA7E,0xAA7F,0xAAE0,0xAAEA,0xABC0,0xABDA,
        0x10A00,0x10A00,0x10A10,0x10A13,0x10A15,0x10A17,0x10A19,0x10A35,0x11103,0x11126,0x11144,0x11144,0x11147,0x11147,0x11380,0x11389,0x1138B,0x1138B,
        0x1138E,0x1138E,0x11390,0x113B5,0x11900,0x11906,0x11909,0x11909,0x1190C,0x11913,0x11915,0x11916,0x11918,0x1192F,0x11A00,0x11A00,0x11A0B,0x11A32,
        0x11A50,0x11A50,0x11A5C,0x11A83,0x11F04,0x11F10,0x11F12,0x11F33],
      [0x94D,0x94D,0x9CD,0x9CD,0xACD,0xACD,0xB4D,0xB4D,0xC4D,0xC4D,0xD4D,0xD4D,0x1039,0x1039,0x17D2,0x17D2,0x1A60,0x1A60,
        0x1B44,0x1B44,0x1BAB,0x1BAB,0xA9C0,0xA9C0,0xAAF6,0xAAF6,0x10A3F,0x10A3F,0x11133,0x11133,0x113D0,0x113D0,0x1193E,0x1193E,0x11A47,0x11A47,
        0x11A99,0x11A99,0x11F42,0x11F42],
      [0x300,0x36F,0x483,0x487,0x488,0x489,0x591,0x5BD,0x5BF,0x5BF,0x5C1,0x5C2,0x5C4,0x5C5,0x5C7,0x5C7,0x610,0x61A,
        0x64B,0x65F,0x670,0x670,0x6D6,0x6DC,0x6DF,0x6E4,0x6E7,0x6E8,0x6EA,0x6ED,0x711,0x711,0x730,0x74A,0x7A6,0x7B0,
        0x7EB,0x7F3,0x7FD,0x7FD,0x816,0x819,0x81B,0x823,0x825,0x827,0x829,0x82D,0x859,0x85B,0x897,0x89F,0x8CA,0x8E1,
        0x8E3,0x902,0x93A,0x93A,0x93C,0x93C,0x941,0x948,0x951,0x957,0x962,0x963,0x981,0x981,0x9BC,0x9BC,0x9BE,0x9BE,
        0x9C1,0x9C4,0x9D7,0x9D7,0x9E2,0x9E3,0x9FE,0x9FE,0xA01,0xA02,0xA3C,0xA3C,0xA41,0xA42,0xA47,0xA48,0xA4B,0xA4D,
        0xA51,0xA51,0xA70,0xA71,0xA75,0xA75,0xA81,0xA82,0xABC,0xABC,0xAC1,0xAC5,0xAC7,0xAC8,0xAE2,0xAE3,0xAFA,0xAFF,
        0xB01,0xB01,0xB3C,0xB3C,0xB3E,0xB3E,0xB3F,0xB3F,0xB41,0xB44,0xB55,0xB56,0xB57,0xB57,0xB62,0xB63,0xB82,0xB82,
        0xBBE,0xBBE,0xBC0,0xBC0,0xBCD,0xBCD,0xBD7,0xBD7,0xC00,0xC00,0xC04,0xC04,0xC3C,0xC3C,0xC3E,0xC40,0xC46,0xC48,
        0xC4A,0xC4C,0xC55,0xC56,0xC62,0xC63,0xC81,0xC81,0xCBC,0xCBC,0xCBF,0xCBF,0xCC0,0xCC0,0xCC2,0xCC2,0xCC6,0xCC6,
        0xCC7,0xCC8,0xCCA,0xCCB,0xCCC,0xCCD,0xCD5,0xCD6,0xCE2,0xCE3,0xD00,0xD01,0xD3B,0xD3C,0xD3E,0xD3E,0xD41,0xD44,
        0xD57,0xD57,0xD62,0xD63,0xD81,0xD81,0xDCA,0xDCA,0xDCF,0xDCF,0xDD2,0xDD4,0xDD6,0xDD6,0xDDF,0xDDF,0xE31,0xE31,
        0xE34,0xE3A,0xE47,0xE4E,0xEB1,0xEB1,0xEB4,0xEBC,0xEC8,0xECE,0xF18,0xF19,0xF35,0xF35,0xF37,0xF37,0xF39,0xF39,
        0xF71,0xF7E,0xF80,0xF84,0xF86,0xF87,0xF8D,0xF97,0xF99,0xFBC,0xFC6,0xFC6,0x102D,0x1030,0x1032,0x1037,0x103A,0x103A,
        0x103D,0x103E,0x1058,0x1059,0x105E,0x1060,0x1071,0x1074,0x1082,0x1082,0x1085,0x1086,0x108D,0x108D,0x109D,0x109D,0x135D,0x135F,
        0x1712,0x1714,0x1715,0x1715,0x1732,0x1733,0x1734,0x1734,0x1752,0x1753,0x1772,0x1773,0x17B4,0x17B5,0x17B7,0x17BD,0x17C6,0x17C6,
        0x17C9,0x17D1,0x17D3,0x17D3,0x17DD,0x17DD,0x180B,0x180D,0x180F,0x180F,0x1885,0x1886,0x18A9,0x18A9,0x1920,0x1922,0x1927,0x1928,
        0x1932,0x1932,0x1939,0x193B,0x1A17,0x1A18,0x1A1B,0x1A1B,0x1A56,0x1A56,0x1A58,0x1A5E,0x1A62,0x1A62,0x1A65,0x1A6C,0x1A73,0x1A7C,
        0x1A7F,0x1A7F,0x1AB0,0x1ABD,0x1ABE,0x1ABE,0x1ABF,0x1ADD,0x1AE0,0x1AEB,0x1B00,0x1B03,0x1B34,0x1B34,0x1B35,0x1B35,0x1B36,0x1B3A,
        0x1B3B,0x1B3B,0x1B3C,0x1B3C,0x1B3D,0x1B3D,0x1B42,0x1B42,0x1B43,0x1B43,0x1B6B,0x1B73,0x1B80,0x1B81,0x1BA2,0x1BA5,0x1BA8,0x1BA9,
        0x1BAA,0x1BAA,0x1BAC,0x1BAD,0x1BE6,0x1BE6,0x1BE8,0x1BE9,0x1BED,0x1BED,0x1BEF,0x1BF1,0x1BF2,0x1BF3,0x1C2C,0x1C33,0x1C36,0x1C37,
        0x1CD0,0x1CD2,0x1CD4,0x1CE0,0x1CE2,0x1CE8,0x1CED,0x1CED,0x1CF4,0x1CF4,0x1CF8,0x1CF9,0x1DC0,0x1DFF,0x200D,0x200D,0x20D0,0x20DC,
        0x20DD,0x20E0,0x20E1,0x20E1,0x20E2,0x20E4,0x20E5,0x20F0,0x2CEF,0x2CF1,0x2D7F,0x2D7F,0x2DE0,0x2DFF,0x302A,0x302D,0x302E,0x302F,
        0x3099,0x309A,0xA66F,0xA66F,0xA670,0xA672,0xA674,0xA67D,0xA69E,0xA69F,0xA6F0,0xA6F1,0xA802,0xA802,0xA806,0xA806,0xA80B,0xA80B,
        0xA825,0xA826,0xA82C,0xA82C,0xA8C4,0xA8C5,0xA8E0,0xA8F1,0xA8FF,0xA8FF,0xA926,0xA92D,0xA947,0xA951,0xA953,0xA953,0xA980,0xA982,
        0xA9B3,0xA9B3,0xA9B6,0xA9B9,0xA9BC,0xA9BD,0xA9E5,0xA9E5,0xAA29,0xAA2E,0xAA31,0xAA32,0xAA35,0xAA36,0xAA43,0xAA43,0xAA4C,0xAA4C,
        0xAA7C,0xAA7C,0xAAB0,0xAAB0,0xAAB2,0xAAB4,0xAAB7,0xAAB8,0xAABE,0xAABF,0xAAC1,0xAAC1,0xAAEC,0xAAED,0xABE5,0xABE5,0xABE8,0xABE8,
        0xABED,0xABED,0xFB1E,0xFB1E,0xFE00,0xFE0F,0xFE20,0xFE2F,0xFF9E,0xFF9F,0x101FD,0x101FD,0x102E0,0x102E0,0x10376,0x1037A,0x10A01,0x10A03,
        0x10A05,0x10A06,0x10A0C,0x10A0F,0x10A38,0x10A3A,0x10AE5,0x10AE6,0x10D24,0x10D27,0x10D69,0x10D6D,0x10EAB,0x10EAC,0x10EFA,0x10EFF,0x10F46,0x10F50,
        0x10F82,0x10F85,0x11001,0x11001,0x11038,0x11046,0x11070,0x11070,0x11073,0x11074,0x1107F,0x11081,0x110B3,0x110B6,0x110B9,0x110BA,0x110C2,0x110C2,
        0x11100,0x11102,0x11127,0x1112B,0x1112D,0x11132,0x11134,0x11134,0x11173,0x11173,0x11180,0x11181,0x111B6,0x111BE,0x111C0,0x111C0,0x111C9,0x111CC,
        0x111CF,0x111CF,0x1122F,0x11231,0x11234,0x11234,0x11235,0x11235,0x11236,0x11237,0x1123E,0x1123E,0x11241,0x11241,0x112DF,0x112DF,0x112E3,0x112EA,
        0x11300,0x11301,0x1133B,0x1133C,0x1133E,0x1133E,0x11340,0x11340,0x1134D,0x1134D,0x11357,0x11357,0x11366,0x1136C,0x11370,0x11374,0x113B8,0x113B8,
        0x113BB,0x113C0,0x113C2,0x113C2,0x113C5,0x113C5,0x113C7,0x113C9,0x113CE,0x113CE,0x113CF,0x113CF,0x113D2,0x113D2,0x113E1,0x113E2,0x11438,0x1143F,
        0x11442,0x11444,0x11446,0x11446,0x1145E,0x1145E,0x114B0,0x114B0,0x114B3,0x114B8,0x114BA,0x114BA,0x114BD,0x114BD,0x114BF,0x114C0,0x114C2,0x114C3,
        0x115AF,0x115AF,0x115B2,0x115B5,0x115BC,0x115BD,0x115BF,0x115C0,0x115DC,0x115DD,0x11633,0x1163A,0x1163D,0x1163D,0x1163F,0x11640,0x116AB,0x116AB,
        0x116AD,0x116AD,0x116B0,0x116B5,0x116B6,0x116B6,0x116B7,0x116B7,0x1171D,0x1171D,0x1171F,0x1171F,0x11722,0x11725,0x11727,0x1172B,0x1182F,0x11837,
        0x11839,0x1183A,0x11930,0x11930,0x1193B,0x1193C,0x1193D,0x1193D,0x11943,0x11943,0x119D4,0x119D7,0x119DA,0x119DB,0x119E0,0x119E0,0x11A01,0x11A0A,
        0x11A33,0x11A38,0x11A3B,0x11A3E,0x11A51,0x11A56,0x11A59,0x11A5B,0x11A8A,0x11A96,0x11A98,0x11A98,0x11B60,0x11B60,0x11B62,0x11B64,0x11B66,0x11B66,
        0x11C30,0x11C36,0x11C38,0x11C3D,0x11C3F,0x11C3F,0x11C92,0x11CA7,0x11CAA,0x11CB0,0x11CB2,0x11CB3,0x11CB5,0x11CB6,0x11D31,0x11D36,0x11D3A,0x11D3A,
        0x11D3C,0x11D3D,0x11D3F,0x11D45,0x11D47,0x11D47,0x11D90,0x11D91,0x11D95,0x11D95,0x11D97,0x11D97,0x11EF3,0x11EF4,0x11F00,0x11F01,0x11F36,0x11F3A,
        0x11F40,0x11F40,0x11F41,0x11F41,0x11F5A,0x11F5A,0x13440,0x13440,0x13447,0x13455,0x1611E,0x16129,0x1612D,0x1612F,0x16AF0,0x16AF4,0x16B30,0x16B36,
        0x16F4F,0x16F4F,0x16F8F,0x16F92,0x16FE4,0x16FE4,0x16FF0,0x16FF1,0x1BC9D,0x1BC9E,0x1CF00,0x1CF2D,0x1CF30,0x1CF46,0x1D165,0x1D166,0x1D167,0x1D169,
        0x1D16D,0x1D172,0x1D17B,0x1D182,0x1D185,0x1D18B,0x1D1AA,0x1D1AD,0x1D242,0x1D244,0x1DA00,0x1DA36,0x1DA3B,0x1DA6C,0x1DA75,0x1DA75,0x1DA84,0x1DA84,
        0x1DA9B,0x1DA9F,0x1DAA1,0x1DAAF,0x1E000,0x1E006,0x1E008,0x1E018,0x1E01B,0x1E021,0x1E023,0x1E024,0x1E026,0x1E02A,0x1E08F,0x1E08F,0x1E130,0x1E136,
        0x1E2AE,0x1E2AE,0x1E2EC,0x1E2EF,0x1E4EC,0x1E4EF,0x1E5EE,0x1E5EF,0x1E6E3,0x1E6E3,0x1E6E6,0x1E6E6,0x1E6EE,0x1E6EF,0x1E6F5,0x1E6F5,0x1E8D0,0x1E8D6,
        0x1E944,0x1E94A,0x1F3FB,0x1F3FF,0xE0020,0xE007F,0xE0100,0xE01EF]
    ]);
    function inRanges(code,ranges){
      let low=0,high=ranges.length/2-1;
      while(low<=high){
        const i=(low+high)>>1;
        if(code<ranges[2*i])high=i-1;
        else if(code>ranges[2*i+1])low=i+1;
        else return true;
      }
      return false;
    }
    const bounds=[0];
    let mark;
    try{mark=new RegExp('\\p{Mark}','u');}catch(ignored){}
    let index=0,previous=-1,regional=0,previousHangul='',indicState=0;
    for(const character of value){
      const code=character.codePointAt(0);
      const flag=code>=0x1f1e6&&code<=0x1f1ff;
      const hangul=hangulType(code);
      const joinsHangul=previousHangul==='L'&&['L','V','LV','LVT'].includes(hangul)||
        ['LV','V'].includes(previousHangul)&&['V','T'].includes(hangul)||
        ['LVT','T'].includes(previousHangul)&&hangul==='T';
      const consonant=inRanges(code,indic[0]);
      const joinsIndic=consonant&&indicState===2;
      if(consonant)indicState=1;
      else if(indicState&&inRanges(code,indic[1]))indicState=2;
      else if(indicState&&!inRanges(code,indic[2]))indicState=0;
      const fallbackExtension=joinsHangul||code===0x200d||previous===0x200d||code>=0x1f3fb&&code<=0x1f3ff||
        code>=0xfe00&&code<=0xfe0f||code>=0xe0020&&code<=0xe007f||code>=0xe0100&&code<=0xe01ef||
        code===10&&previous===13||flag&&regional%2===1||mark&&mark.test(character);
      if(index&&!joinsIndic&&(native?native.has(index):!fallbackExtension))bounds.push(index);
      regional=flag?regional+1:0;
      index+=character.length;previous=code;previousHangul=hangul;
    }
    if(index)bounds.push(index);
    return bounds;
  }
  let current=state.selected&&state.selected.isConnected?state.selected:focused(document);
  if(current&&!current.matches(selector))current=null;
  if(state.editing&&(!state.editing.isConnected||focused(document)!==state.editing))state.editing=null;
  if(!activate&&state.editing){
    const field=state.editing;
    if(dx){
      const direction=field.ownerDocument.defaultView.getComputedStyle(field).direction;
      if(field.isContentEditable){
        const selection=field.ownerDocument.getSelection();
        if(selection&&selection.anchorNode&&field.contains(selection.anchorNode)&&typeof selection.modify==='function'){
          selection.modify('move',dx<0?'left':'right','character');
          return null;
        }
      }else if(typeof field.selectionStart==='number'){
        const offset=direction==='rtl'?-dx:dx;
        const bounds=graphemeBounds(field.value);
        const first=field.selectionStart,last=field.selectionEnd;
        let at=offset<0?0:field.value.length;
        if(offset<0){
          for(const boundary of bounds){
            if(boundary>first||boundary===first&&first===last)break;
            at=boundary;
          }
        }else{
          for(const boundary of bounds){
            if(boundary>last||boundary===last&&first!==last){at=boundary;break;}
          }
        }
        field.setSelectionRange(at,at);
        return null;
      }
    }
    field.blur();state.editing=null;
  }
  if(activate&&current)return activation(current);
  const position=current?visiblePoint(current):null;
  const origin=position||[left+width*.4,top+height*.28];
  let best=null, score=Infinity, inspected=0;
  function collect(root,depth){
    if(depth>8||inspected>=2200)return;
    for(const e of root.querySelectorAll('*')){
      if(inspected>=2200)return;
      if(e.shadowRoot)collect(e.shadowRoot,depth+1);
      if(e.tagName==='IFRAME'){
        const sub=embedded(e);
        if(sub&&clippedRects(e).length&&!blocked(e))collect(sub,depth+1);
        continue;
      }
      if(e===current||!e.matches(selector))continue;
      const rects=clippedRects(e);
      if(!rects.length||blocked(e))continue;
      inspected++;
      const p=visiblePoint(e,rects);
      if(!p)continue;
      const vx=p[0]-origin[0],vy=p[1]-origin[1];
      const ahead=vx*dx+vy*dy,side=Math.abs(dx?vy:vx);
      if(position&&ahead<4&&!activate)continue;
      const cost=position&&!activate?ahead+side*2.4:Math.hypot(vx,vy);
      if(cost<score){best=e; score=cost;}
    }
  }
  collect(document,0);
  if(!best){if(!activate)scrollAt(current||focused(document));return null;}
  select(best);
  return activate?activation(best):null;
})"""
        /**
         * torusapps.com has its own remote control for TVs (window.torusRemote), so on that site the arrows go to it
         * and the two always agree on what is selected. Every other site uses the link picker above.
         */
        private val PAGE_FUNCTION = """(function(dx,dy,activate){
  const pick=${LINK_FUNCTION};
  if(location.origin!=='$TORUS_ORIGIN'||typeof window.torusRemote!=='function'||
    !document.documentElement.classList.contains('tv'))return pick(dx,dy,activate);
  const state=window.__torusSpatial||(window.__torusSpatial={});
  if(state.selected){state.selected.removeAttribute('data-torus-focus');state.selected=null;}
  if(activate||state.editing&&dx)return pick(dx,dy,activate);
  if(state.guard)state.guard();
  return window.torusRemote(dx,dy)?null:pick(dx,dy,false);
})"""
    }
}
