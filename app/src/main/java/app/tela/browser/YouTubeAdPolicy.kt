package app.tela.browser

/**
 * YouTube ad mitigation, Brave/uBO-style (v0.2.1).
 *
 * v0.1.4-v0.2.0 bug: ad detection matched `.ytp-ad-module` /
 * `[class*="AdOverlay"]`, which exist in the DOM even with no ad, so the
 * script muted, set playbackRate=16 and seeked to duration-0.1 on the MAIN
 * video. Fixed by: (1) never seeking, (2) strict detection only — the
 * `ad-showing` class on the player element itself PLUS a visible ad
 * element, (3) JSON pruning of ad placements (how Brave/uBO actually
 * prevent most instream ads), (4) visible-only skip clicks, (5) mute/rate
 * capped at 4x with the user's prior values restored.
 */
object YouTubeAdPolicy {

    /** Keys deleted from parsed player JSON (uBO json-prune equivalents). */
    val PRUNE_KEYS = listOf(
        "adPlacements", "adSlots", "playerAds", "adBreakHeartbeatParams",
    )

    /** Strict: class must be on the player element itself. */
    const val AD_PLAYER_SELECTOR =
        "#movie_player.ad-showing,.html5-video-player.ad-showing"

    /** Specific skip buttons only; broad [class*="skip-ad"] removed. */
    const val SKIP_SELECTOR =
        ".ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern," +
            "button.ytp-ad-skip-button-slot"

    /** Visible ad evidence required in addition to [AD_PLAYER_SELECTOR]. */
    const val AD_EVIDENCE_SELECTOR =
        ".ytp-ad-text,.ytp-ad-preview-text,.ytp-ad-duration-remaining," +
            ".ytp-ad-simple-ad-badge"

    const val MAX_AD_RATE = 4.0

    fun script(): String {
        val keys = PRUNE_KEYS.joinToString(",") { "'$it'" }
        return """
            (function(){
              try{
                if(window.__telaYt) return; window.__telaYt=1;
                var PRUNE=[$keys];
                function prune(obj,depth){
                  try{
                    if(!obj || typeof obj!=='object' || depth>12) return obj;
                    if(Array.isArray(obj)){
                      for(var i=0;i<obj.length;i++) prune(obj[i],depth+1);
                      return obj;
                    }
                    for(var k=0;k<PRUNE.length;k++){
                      if(Object.prototype.hasOwnProperty.call(obj,PRUNE[k])){
                        try{ delete obj[PRUNE[k]]; }catch(e){}
                      }
                    }
                    for(var key in obj){
                      try{
                        var val=obj[key];
                        if(val && typeof val==='object') prune(val,depth+1);
                      }catch(e){}
                    }
                  }catch(e){}
                  return obj;
                }
                // Brave/uBO-style: strip ad placements from player JSON
                // before YouTube's own code can schedule instream ads.
                try{
                  var realParse=JSON.parse;
                  if(!realParse.__telaPrune){
                    var wrapped=function(text,reviver){
                      var out=realParse.call(this,text,reviver);
                      try{
                        if(out && typeof out==='object') prune(out,0);
                      }catch(e){}
                      return out;
                    };
                    wrapped.__telaPrune=1;
                    JSON.parse=wrapped;
                  }
                }catch(e){}
                function pruneInitial(){
                  try{
                    if(window.ytInitialPlayerResponse)
                      prune(window.ytInitialPlayerResponse,0);
                  }catch(e){}
                  try{
                    if(window.ytInitialData) prune(window.ytInitialData,0);
                  }catch(e){}
                }
                pruneInitial();
                try{
                  var stored=window.ytInitialPlayerResponse;
                  Object.defineProperty(window,'ytInitialPlayerResponse',{
                    configurable:true, enumerable:true,
                    get:function(){ return stored; },
                    set:function(v){ try{ prune(v,0); }catch(e){} stored=v; }
                  });
                }catch(e){}
                var css='.ytp-ad-overlay-container,.ytp-ad-text-overlay,'+
                  '#masthead-ad,ytd-ad-slot-renderer,ytd-promoted-sparkles-web-renderer,'+
                  'ytd-display-ad-renderer,#player-ads,.ytp-ad-image-overlay,'+
                  'tp-yt-paper-dialog.ytd-popup-container{display:none !important;}';
                var st=document.createElement('style'); st.textContent=css;
                (document.head||document.documentElement).appendChild(st);
                function visible(el){
                  try{
                    if(!el || el.disabled) return false;
                    var r=el.getBoundingClientRect();
                    if(!r || r.width<=0 || r.height<=0) return false;
                    var cs=getComputedStyle(el);
                    if(cs.display==='none' || cs.visibility==='hidden' ||
                       parseFloat(cs.opacity)===0) return false;
                    if(el.offsetParent===null && cs.position!=='fixed')
                      return false;
                    return true;
                  }catch(e){ return false; }
                }
                var saved=null; // {muted, rate} of the user, while we override
                function restore(v){
                  try{
                    if(saved && v){
                      v.muted=saved.muted;
                      v.playbackRate=saved.rate;
                    }
                  }catch(e){}
                  saved=null;
                }
                function strictAdShowing(){
                  try{
                    if(!document.querySelector('$AD_PLAYER_SELECTOR'))
                      return false;
                    var skip=document.querySelector('$SKIP_SELECTOR');
                    if(visible(skip)) return true;
                    var ev=document.querySelectorAll('$AD_EVIDENCE_SELECTOR');
                    for(var i=0;i<ev.length;i++){
                      if(visible(ev[i]) &&
                         (ev[i].textContent||'').trim().length>0) return true;
                    }
                    return false;
                  }catch(e){ return false; }
                }
                function tick(){
                  try{
                    pruneInitial();
                    var v=document.querySelector('video');
                    var skip=document.querySelector('$SKIP_SELECTOR');
                    if(visible(skip)){ skip.click(); }
                    if(strictAdShowing() && v){
                      if(!saved){
                        saved={muted:v.muted, rate:v.playbackRate||1};
                      }
                      if(!v.muted) v.muted=true;
                      if(v.playbackRate<$MAX_AD_RATE)
                        v.playbackRate=$MAX_AD_RATE;
                      // Never seek: seeking was the v0.2.0 bug that
                      // fast-forwarded and ended the main video.
                    }else{
                      restore(v);
                    }
                  }catch(e){}
                }
                document.addEventListener('visibilitychange',function(){
                  try{
                    if(document.hidden)
                      restore(document.querySelector('video'));
                  }catch(e){}
                });
                document.addEventListener('ended',function(){
                  try{ restore(document.querySelector('video')); }catch(e){}
                },true);
                window.addEventListener('pagehide',function(){
                  try{ restore(document.querySelector('video')); }catch(e){}
                });
                tick(); setInterval(tick,500);
              }catch(e){}
            })();
        """.trimIndent()
    }
}
