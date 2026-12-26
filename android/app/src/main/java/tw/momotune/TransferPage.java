package tw.momotune;

import java.util.List;
import java.util.TreeSet;

/** 無線傳書的網頁（給手機與電腦看）；不引用任何外部資源，變數一律跳脫。 */
final class TransferPage {
    /** 內嵌樣式與程式的 CSP 識別碼，App 每次啟動都不同。 */
    static final String NONCE = TransferAuth.token();

    private static final String CSS = "*{box-sizing:border-box}body{font:18px/1.6 sans-serif;margin:0 auto;padding:1em;max-width:42em;color:#111;background:#fff}"
            + "h1{font-size:1.5em;margin:.3em 0}h2{font-size:1.2em;margin:1.6em 0 .4em;border-top:1px solid #999;padding-top:.8em}"
            + "button,input[type=file]{font:inherit;min-height:48px;width:100%}button{border:2px solid #111;border-radius:8px;background:#fff;color:#111;padding:.4em 1em}"
            + "button.main{background:#111;color:#fff;font-size:1.15em}button:disabled{opacity:.5}textarea{font:inherit;width:100%;padding:.5em}"
            + "input.pin{font-size:32px;letter-spacing:.3em;width:100%;padding:.2em;text-align:center}progress{width:100%;height:24px}"
            + "ul{list-style:none;padding:0;margin:0}li{border-bottom:1px solid #ccc;padding:.6em 0;overflow-wrap:anywhere}li a{color:#111}"
            + ".row{display:flex;align-items:center;gap:.8em}.row>span{flex:1;min-width:0}.row button{width:auto}"
            + "small{color:#555}.msg{border:2px solid #111;border-radius:8px;padding:.6em;white-space:pre-line;overflow-wrap:anywhere}";

    private static final String WARN = "<p><small>這裡沒有加密（HTTP），同一個網路的人仍可能看到傳輸內容。只在可信任的家用網路使用，用完請在閱讀器上關閉。</small></p>";

    /** 一次傳一個檔，才能個別顯示進度與結果；沒有 JavaScript 時表單照樣能用。 */
    private static final String JS = String.join("\n",
            "(function(){",
            "var $=function(i){return document.getElementById(i)},up=$('up'),tx=$('tx'),busy=false;",
            "function add(t){t.split('\\n').forEach(function(s){var l=document.createElement('li');l.textContent=s;$('res').appendChild(l)})}",
            "function lock(b){busy=b;document.querySelectorAll('button').forEach(function(e){e.disabled=b});$('st').hidden=!b}",
            "function more(){var l=document.createElement('li'),a=document.createElement('a');a.href='/';a.textContent='更新書單';l.appendChild(a);$('res').appendChild(l);l.scrollIntoView({block:'nearest'})}",
            "function send(url,fd,csrf,name,done){",
            " var x=new XMLHttpRequest();x.open('POST',url);x.setRequestHeader('X-CSRF',csrf);",
            " x.upload.onprogress=function(e){if(!e.lengthComputable)return;var p=Math.floor(e.loaded*100/e.total);$('bar').value=p;$('now').textContent=name+'　'+p+'%'+(p==100?'（閱讀器存檔中）':'')};",
            " x.onload=function(){add(x.status==200?x.responseText:'✗ '+name+'：'+x.responseText);done(x.status)};",
            " x.onerror=function(){add('✗ '+name+'：連線中斷，請確認閱讀器還開著，更新書單看有沒有存到再重傳');done(0)};",
            " $('now').textContent=name;$('bar').value=0;x.send(fd)}",
            "up.addEventListener('submit',function(e){",
            " e.preventDefault();if(busy)return;",
            " var q=Array.prototype.slice.call(up.elements.f.files),d=up.dataset,room=+d.room,max=+d.max,ext=d.ext.split(' ');",
            " $('res').textContent='';lock(true);",
            " (function next(){",
            "  var f=q.shift();if(!f){lock(false);up.elements.f.value='';more();return}",
            "  var why=ext.indexOf(f.name.split('.').pop().toLowerCase())<0?'不支援的格式':f.size>max?'超過單檔上限':f.size>room?'閱讀器空間不足':'';",
            "  if(why){add('✗ '+f.name+'：'+why);return next()}",
            "  var b=new FormData();b.append('f',f,f.name);",
            "  send('/upload',b,up.elements.csrf.value,f.name,function(s){",
            "   if(s==200)room-=f.size;",
            "   if((s==0||s==401)&&q.length){add('✗ 後面 '+q.length+' 個檔案還沒傳');q=[]}",
            "   next()})",
            " })()});",
            "tx.addEventListener('submit',function(e){",
            " e.preventDefault();if(busy)return;$('res').textContent='';lock(true);",
            " var b=new FormData();b.append('t',tx.elements.t.value);",
            " send('/text',b,tx.elements.csrf.value,'文字',function(s){lock(false);if(s==200)tx.elements.t.value='';more()})});",
            "document.querySelectorAll('form.del').forEach(function(f){f.addEventListener('submit',function(e){",
            " if(busy||!confirm('刪除「'+f.elements.name.value+'」？'))e.preventDefault()})});",
            "window.addEventListener('beforeunload',function(e){if(busy)e.preventDefault()});",
            "})();");

    private static String shell(String body) {
        return "<!doctype html><html lang=zh-Hant><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>傳書到 momoBOOK</title><style nonce=" + NONCE + ">" + CSS + "</style></head><body>" + body + "</body></html>";
    }

    private static String msg(String m) { return m.isEmpty() ? "" : "<p class=msg role=status>" + TransferHttp.esc(m) + "</p>"; }

    static String login(String token, String m) {
        return shell("<h1>傳書到 momoBOOK</h1>" + msg(m) + "<form method=post action='/login'><input type=hidden name=t value=\"" + TransferHttp.esc(token) + "\">"
                + "<p><label>輸入閱讀器畫面上的 6 位數驗證碼<br><input class=pin name=pin inputmode=numeric pattern='[0-9]{6}' maxlength=6 autocomplete=off required autofocus></label></p>"
                + "<button class=main>登入</button></form>" + WARN);
    }

    static String result(String m) { return shell(msg(m) + "<p><a href='/'>回傳書頁</a></p>"); }

    static String main(String csrf, List<TransferFiles.Entry> books, List<TransferFiles.Entry> notes, long room, long maxFile) {
        String hid = "<input type=hidden name=csrf value=\"" + TransferHttp.esc(csrf) + "\">";
        String exts = String.join(" ", new TreeSet<>(TransferFiles.EXT));
        StringBuilder b = new StringBuilder("<h1>傳書到 momoBOOK</h1>");
        b.append("<form id=up method=post action='/upload' enctype='multipart/form-data' data-room=").append(room).append(" data-max=").append(maxFile)
                .append(" data-ext='").append(exts).append("'>").append(hid)
                .append("<p><input type=file name=f multiple required></p><button class=main>傳送</button></form>")
                .append("<p><small>還可以放 ").append(TransferServer.size(room)).append("，單檔上限 ").append(TransferServer.size(maxFile))
                .append("。傳送時手機和閱讀器都不要關螢幕。<br>格式：").append(exts).append("</small></p>")
                .append("<h2>貼一段文字</h2><form id=tx method=post action='/text' enctype='multipart/form-data'>").append(hid)
                .append("<textarea name=t rows=6 required placeholder='貼上文章或筆記，會變成一本 EPUB（第一行當書名）'></textarea><p><button>存到閱讀器</button></p></form>")
                .append("<div id=st hidden><p id=now></p><progress id=bar max=100 value=0></progress></div><ul id=res aria-live=polite></ul>");
        b.append("<h2>閱讀器上的書</h2>");
        list(b, books, "books", hid);
        b.append("<h2>KOReader 書摘</h2><p><small>在 KOReader 把畫線與筆記匯出成檔案後，會出現在這裡（預設資料夾 koreader/clipboard）。</small></p>");
        list(b, notes, "notes", null);
        b.append("<h2>結束</h2><form method=post action='/logout'>").append(hid).append("<button>登出</button></form>").append(WARN);
        return shell(b.append("<script nonce=").append(NONCE).append(">").append(JS).append("</script>").toString());
    }

    /** hid＝刪除表單要帶的權杖；null 表示這一區只能下載。 */
    private static void list(StringBuilder b, List<TransferFiles.Entry> l, String from, String hid) {
        if (l.isEmpty()) { b.append("<p>沒有檔案</p>"); return; }
        b.append("<ul>");
        for (TransferFiles.Entry e : l.subList(0, Math.min(l.size(), TransferFiles.MAX_LIST))) {
            b.append("<li class=row><span><a href=\"/download?from=").append(from).append("&amp;name=").append(TransferHttp.pct(e.path)).append("\">")
                    .append(TransferHttp.esc(e.path)).append("</a> <small>").append(TransferServer.size(e.size)).append("</small></span>");
            if (hid != null) b.append("<form class=del method=post action='/delete'>").append(hid).append("<input type=hidden name=name value=\"")
                    .append(TransferHttp.esc(e.path)).append("\"><button>刪除</button></form>");
            b.append("</li>");
        }
        b.append("</ul>");
        if (l.size() > TransferFiles.MAX_LIST) b.append("<p>只列出最新的 ").append(TransferFiles.MAX_LIST).append(" 個，共 ").append(l.size()).append(" 個。</p>");
    }

    private TransferPage() {}
}
