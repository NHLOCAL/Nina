package org.nina.app.fonts

import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.map

/** BOOX injects this anonymous stylesheet after font changes, forcing every element to weight 900. */
@OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)
object BooxFontWeightGuard {
    val script = """
        (function(){
          if(window.ninaBooxFontWeightGuard){window.ninaBooxFontWeightGuard.clean();return;}
          var signature=[
            '*',
            'a,a *',
            'input,select,option,button,textarea',
            'input[type="button"],input[type="submit"],input[type="reset"],input[type="image"]'
          ];
          function selector(rule){return (rule.selectorText||'').replace(/\s*,\s*/g,',').trim();}
          function clean(){
            Array.from(document.styleSheets).forEach(function(sheet){
              var owner=sheet.ownerNode;
              if(sheet.href||!owner||owner.tagName.toLowerCase()!=='style'||owner.id||owner.className)return;
              try{
                var rules=Array.from(sheet.cssRules||[]);
                var matched=signature.map(function(expected){return rules.find(function(rule){
                  return selector(rule)===expected&&rule.style&&rule.style.getPropertyValue('font-weight').trim()==='900'
                    &&rule.style.getPropertyPriority('font-weight')==='important';
                });});
                if(matched.every(function(rule){return !!rule;})){
                  matched.forEach(function(rule){rule.style.removeProperty('font-weight');});
                }
              }catch(ignore){}
            });
          }
          var observer=new MutationObserver(clean);
          observer.observe(document,{subtree:true,childList:true,characterData:true});
          window.ninaBooxFontWeightGuard={clean:clean,observer:observer};
          clean();
        })()
    """.trimIndent()

    fun documentStartScript(auditFrames: Boolean = false): String =
        script + if (auditFrames) "\n;$frameAuditScript" else ""

    /** Optional, bounded instrumentation audit. Production reads do not schedule animation frames. */
    private val frameAuditScript = """
        (function(){
          var running=false,ticks=0;
          var audit={state:{frames:0,badFrames:0},start:function(){
            ticks=0;audit.state={frames:0,badFrames:0};
            if(!running){running=true;requestAnimationFrame(tick);}
          }};
          function tick(){
            ticks++;
            var p=document.querySelector('p.calibre1');
            if(p){
              audit.state.frames++;
              if(getComputedStyle(p).fontWeight!==getComputedStyle(document.documentElement).fontWeight)audit.state.badFrames++;
            }
            if(ticks<120)requestAnimationFrame(tick);else running=false;
          }
          window.ninaBooxFrameAudit=audit;audit.start();
        })()
    """.trimIndent()

    /** Transform only runtime HTML resources; archive bytes and publisher styles remain untouched. */
    fun preparePublication(builder: Publication.Builder, auditFrames: Boolean = false) {
        val htmlUrls = (builder.manifest.readingOrder + builder.manifest.resources)
            .filter { it.mediaType?.toString() in setOf("text/html", "application/xhtml+xml") }
            .map { it.url() }.toSet()
        val original = builder.container
        builder.container = object : Container<Resource> by original {
            override fun get(url: Url): Resource? = original[url]?.let { resource ->
                if (url !in htmlUrls) resource else resource.map { bytes -> Try.success(injectIntoHead(bytes, auditFrames)) }
            }
        }
    }

    fun injectIntoHead(bytes: ByteArray, auditFrames: Boolean = false): ByteArray {
        // ASCII insertion preserves UTF-8 and older single-byte text without decoding/re-encoding it.
        val first = bytes.getOrNull(0)?.toInt()?.and(0xff)
        val second = bytes.getOrNull(1)?.toInt()?.and(0xff)
        val charset = when {
            first == 0xff && second == 0xfe || first == '<'.code && second == 0 -> Charsets.UTF_16LE
            first == 0xfe && second == 0xff || first == 0 && second == '<'.code -> Charsets.UTF_16BE
            else -> Charsets.ISO_8859_1
        }
        val html = bytes.toString(charset)
        val head = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE).find(html) ?: return bytes
        val insertion = "<script type=\"text/javascript\">\n//<![CDATA[\n${documentStartScript(auditFrames)}\n//]]>\n</script>"
        return (html.substring(0, head.range.last + 1) + insertion + html.substring(head.range.last + 1)).toByteArray(charset)
    }
}
