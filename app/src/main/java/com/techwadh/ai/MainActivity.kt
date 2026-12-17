package com.techwadh.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.util.Linkify
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.*
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("local", MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor()
    private val clock = Handler(Looper.getMainLooper())
    private val accent = Color.rgb(158,71,13)
    private val ink = Color.rgb(56,38,25)
    private val muted = Color.rgb(113,87,66)
    private val surface = Color.rgb(255,250,242)
    private val panel = Color.rgb(255,232,201)
    private val bg get() = when(prefs.getString("palette","Saffron")) { "Cream" -> Color.rgb(255,249,231); "Warm white" -> Color.rgb(255,253,248); else -> Color.rgb(255,244,228) }
    private val model get() = prefs.getString("model","nvidia/nemotron-3-ultra-550b-a55b") ?: "nvidia/nemotron-3-ultra-550b-a55b"
    private val font get() = prefs.getInt("font",16).toFloat()
    private val markdown by lazy { Markwon.builder(this).usePlugin(TablePlugin.create(this)).build() }
    private lateinit var root: LinearLayout
    private lateinit var chat: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var header: TextView
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var send: TextView
    private lateinit var searchBtn: TextView
    private lateinit var thinkBtn: TextView
    private lateinit var modelBtn: TextView
    private var live: TextView? = null
    private var revision = -1
    private var lastPartial = ""
    private var searchMode = "Auto"
    private var deep = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val tick = object : Runnable {
        override fun run() {
            if(isDestroyed) return
            if(revision != ChatRuntime.revision) { revision=ChatRuntime.revision; render() }
            updateProgress()
            clock.postDelayed(this,250)
        }
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun shape(color:Int, radius:Int=18, stroke:Boolean=false)=GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat(); if(stroke) setStroke(dp(1),Color.rgb(235,210,181)) }
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun label(s:String,size:Float=font,color:Int=ink)=TextView(this).apply{text=s;textSize=size;setTextColor(color);setTextIsSelectable(true);setLineSpacing(dp(3).toFloat(),1.05f)}
    private fun action(s:String, filled:Boolean=false, run:()->Unit)=TextView(this).apply {
        text=s; textSize=14f; gravity=Gravity.CENTER; setTypeface(null,Typeface.BOLD); setTextColor(if(filled) Color.WHITE else accent)
        background=shape(if(filled) accent else panel,18); setPadding(dp(13),dp(10),dp(13),dp(10)); minHeight=dp(42)
        setOnClickListener{ if(prefs.getBoolean("haptic",true)) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); run() }
    }
    private fun gap(parent:LinearLayout,n:Int=8) { parent.addView(View(this),LinearLayout.LayoutParams(if(parent.orientation==LinearLayout.HORIZONTAL)dp(n) else 1,if(parent.orientation==LinearLayout.VERTICAL)dp(n) else 1)) }
    private fun addAction(parent:LinearLayout,s:String,run:()->Unit) { parent.addView(action(s,run=run));gap(parent,6) }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun active()=ChatStore.active()
    private fun busy()=ChatRuntime.active!=null
    private fun canChange():Boolean { if(busy()){toast("Stop or finish the current response first.");return false};return true }

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        ChatStore.init(this)
        searchMode=prefs.getString("search_mode","Auto") ?: "Auto"; deep=prefs.getBoolean("deep_default",false)
        tts=TextToSpeech(this){ttsReady=it==TextToSpeech.SUCCESS}
        buildUi()
        if(readKey("nvidia").isBlank()) keysDialog()
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("asked_notify",false)) {
            prefs.edit().putBoolean("asked_notify",true).apply(); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),101)
        }
        clock.post(tick)
    }
    private fun buildUi() {
        window.statusBarColor=bg;window.navigationBarColor=bg
        window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root=col().apply{setBackgroundColor(bg);setPadding(dp(16),dp(8),dp(16),dp(8))}
        setContentView(root)
        if(android.os.Build.VERSION.SDK_INT>=35) {
            root.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime());v.setPadding(dp(16)+b.left,dp(8)+b.top,dp(16)+b.right,dp(8)+b.bottom);i}
            root.requestApplyInsets()
        }
        val bar=row()
        addAction(bar,"☰"){drawer()}
        header=label("Techwadh AI",20f).apply{setTypeface(null,Typeface.BOLD);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END}
        bar.addView(header,LinearLayout.LayoutParams(0,-2,1f))
        addAction(bar,"＋"){if(canChange()){ChatStore.newChat();input.text.clear();render()}}
        addAction(bar,"⚙"){settings()}
        root.addView(bar);gap(root,6)
        modelBtn=action(model.substringAfterLast('/')){modelDialog()};root.addView(modelBtn)
        scroll=ScrollView(this).apply{isFillViewport=true};chat=col();scroll.addView(chat)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        status=label("",12f,muted);root.addView(status)
        val composer=col().apply{background=shape(surface,24,true);setPadding(dp(10),dp(7),dp(10),dp(7))}
        input=EditText(this).apply{hint="Ask anything…";setTextColor(ink);setHintTextColor(muted);setBackgroundColor(Color.TRANSPARENT);setPadding(dp(7),dp(9),dp(7),dp(9));maxLines=5;inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE;textSize=font}
        composer.addView(input)
        val tools=row()
        searchBtn=action("Search: "+searchMode){if(canChange()){val modes=arrayOf("Auto","On","Off");AlertDialog.Builder(this).setTitle("Web search").setItems(modes){_,i->searchMode=modes[i];prefs.edit().putString("search_mode",searchMode).apply();updateProgress()}.show()}}
        tools.addView(searchBtn);gap(tools,5)
        thinkBtn=action(if(deep)"Deep" else "Fast"){if(canChange()){deep=!deep;updateProgress()}}
        tools.addView(thinkBtn);gap(tools,5)
        tools.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        addAction(tools,"Mic"){voice()}
        send=action("↑",true){if(busy())ChatRuntime.stop() else submit()}
        tools.addView(send);composer.addView(tools);root.addView(composer)
        root.alpha=0.85f;root.animate().alpha(1f).setDuration(180).start()
        render()
    }
    private fun render() {
        val c=active()
        header.text=if(c.temporary)"Incognito" else if(c.title=="New chat")"Techwadh AI" else c.title
        modelBtn.text=model.substringAfterLast('/')
        chat.removeAllViews();live=null;lastPartial=""
        if(c.messages.length()==0) {
            gap(chat,55)
            chat.addView(label("✳",48f,accent).apply{gravity=Gravity.CENTER})
            chat.addView(label("What shall we explore?",26f).apply{gravity=Gravity.CENTER;setTypeface(null,Typeface.BOLD)})
            chat.addView(label(if(c.temporary)"This chat is not saved on the device." else "Your personal intelligence companion",14f,muted).apply{gravity=Gravity.CENTER})
            gap(chat,20)
            for(p in listOf("Search the web","Write some code","Explore an idea","Learn something new")) {
                chat.addView(action(p){input.setText(p+": ");input.requestFocus()});gap(chat,8)
            }
        }
        for(i in 0 until c.messages.length()) {
            val m=c.messages.getJSONObject(i)
            val user=m.optString("role")=="user";val text=m.optString("content")
            val bubble=col().apply{background=shape(if(user)panel else surface,18);setPadding(dp(13),dp(12),dp(13),dp(12))}
            bubble.addView(label(if(user)"You" else "Techwadh AI",12f,accent).apply{setTypeface(null,Typeface.BOLD)})
            if(user) bubble.addView(label(text)) else renderMarkdown(bubble,text)
            val sources=m.optJSONArray("sources")
            if(sources!=null && sources.length()>0) {
                gap(bubble,10);bubble.addView(label("Sources",13f,accent))
                for(k in 0 until sources.length()) {
                    val s=sources.getJSONObject(k);val u=s.optString("url")
                    val card=label("["+(k+1)+"] "+s.optString("title")+"\n"+u+"\n"+s.optString("date"),13f,muted).apply{background=shape(panel,12);setPadding(dp(10),dp(8),dp(10),dp(8));setLinkTextColor(accent);Linkify.addLinks(this,Linkify.WEB_URLS)}
                    bubble.addView(card);gap(bubble,4)
                }
            }
            if(!user) {
                val count=m.optInt("usage",-1)
                val note=if(count>=0)"Tokens: "+count else "Tokens: ~"+(text.length/4).coerceAtLeast(1)+" output (estimate)"
                bubble.addView(label(note+if(m.optBoolean("incomplete"))" · Incomplete" else "",11f,muted))
            }
            val actions=row();addAction(actions,"Copy"){copy(text)}
            if(user) addAction(actions,"Edit"){if(canChange())edit(c,i,text)}
            else {
                addAction(actions,"Share"){share(text)}
                addAction(actions,"Read"){speak(text)}
                if(i==c.messages.length()-1) addAction(actions,"Retry"){if(canChange())retry(c)}
            }
            val actionScroll=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false;addView(actions)}
            gap(bubble,6);bubble.addView(actionScroll)
            chat.addView(bubble);gap(chat,10)
        }
        if(c.messages.length()>0 && c.messages.optJSONObject(c.messages.length()-1)?.optString("role")=="user" && !busy()) chat.addView(action("Retry last request"){retry(c)})
        scroll.post{scroll.fullScroll(View.FOCUS_DOWN)}
        updateProgress()
    }
    private fun renderMarkdown(parent:LinearLayout,text:String) {
        val fence=Regex("(?s)\u0060\u0060\u0060([^\\n]*)\\n(.*?)\u0060\u0060\u0060")
        var at=0
        fun prose(s:String){if(s.isNotBlank()){val t=label("");t.setLinkTextColor(accent);markdown.setMarkdown(t,s);parent.addView(t)}}
        for(m in fence.findAll(text)) {
            prose(text.substring(at,m.range.first))
            val code=m.groupValues[2]
            val block=col().apply{background=shape(panel,12);setPadding(dp(9),dp(8),dp(9),dp(8))}
            val bar=row();bar.addView(label(m.groupValues[1].ifBlank{"Code"},12f,muted),LinearLayout.LayoutParams(0,-2,1f));addAction(bar,"Copy code"){copy(code)};block.addView(bar)
            val span=SpannableString(code)
            val words=Regex("\\b(fun|class|val|var|def|import|return|if|else|for|while|public|private|const|let|function|true|false|null|new|print|package|echo|export)\\b")
            for(w in words.findAll(code))span.setSpan(ForegroundColorSpan(accent),w.range.first,w.range.last+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val view=label("",14f).apply{typeface=Typeface.MONOSPACE;this.text=span;setHorizontallyScrolling(true)}
            block.addView(HorizontalScrollView(this).apply{addView(view)});parent.addView(block);gap(parent,7);at=m.range.last+1
        }
        prose(text.substring(at))
    }
    private fun updateProgress() {
        val j=ChatRuntime.active
        searchBtn.text="Search: "+searchMode;thinkBtn.text=if(deep)"Deep" else "Fast";send.text=if(j==null)"↑" else "■"
        if(j==null){status.text=if(ChatRuntime.errorChat==active().id)ChatRuntime.lastError else "";return}
        status.text=j.phase+" · "+((SystemClock.elapsedRealtime()-j.started)/1000)+"s"
        if(j.id!=active().id)return
        if(j.partial.isNotEmpty() && j.partial!=lastPartial) {
            val near=scroll.getChildAt(0).bottom-(scroll.height+scroll.scrollY)<dp(110)
            val t=live ?: label("").also{val b=col().apply{background=shape(surface,18);setPadding(dp(13),dp(12),dp(13),dp(12))};b.addView(label("Techwadh AI",12f,accent));b.addView(it);chat.addView(b);live=it}
            markdown.setMarkdown(t,j.partial);lastPartial=j.partial
            if(near)scroll.post{scroll.fullScroll(View.FOCUS_DOWN)}
        }
    }
    private fun submit() {
        val q=input.text.toString().trim();if(q.isBlank()||busy())return
        val c=active()
        start(c,q,searchMode,deep,false)
    }
    private fun start(c:ChatStore.Conversation,q:String,mode:String,thinking:Boolean,already:Boolean) {
        if(busy())return
        val n=readKey("nvidia");val t=readKey("tavily")
        if(n.isBlank() || ((mode=="On" || (mode=="Auto"&&SearchRules.shouldSearch(q)))&&t.isBlank())){keysDialog();return}
        val context=JSONArray(c.messages.toString())
        if(already && context.length()>0)context.remove(context.length()-1)
        if(!already)ChatStore.appendUser(c,q,mode,thinking)
        input.text.clear();(getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken,0)
        val j=ChatRuntime.Job(c.id,q,context,n,t,model,mode,thinking,prefs.getString("instructions","") ?: "",prefs.getInt("tokens",if(thinking)4096 else 2048),prefs.getFloat("temperature",0.3f).toDouble(),prefs.getBoolean("notify",true),prefs.getBoolean("background",true))
        ChatRuntime.lastError="";ChatRuntime.active=j
        try{startForegroundService(Intent(this,ChatService::class.java))}
        catch(e:Exception){ChatRuntime.active=null;ChatRuntime.lastError="Could not start AI processing. Retry.";ChatRuntime.errorChat=c.id}
        render()
    }
    private fun retry(c:ChatStore.Conversation) {
        if(!canChange())return
        var i=c.messages.length()-1
        while(i>=0 && c.messages.getJSONObject(i).optString("role")!="user")i--
        if(i<0)return
        val m=c.messages.getJSONObject(i)
        ChatStore.truncate(c,i+1)
        start(c,m.optString("content"),m.optString("search",searchMode),m.optBoolean("deep",deep),true)
    }
    private fun edit(c:ChatStore.Conversation,i:Int,old:String) {
        val field=EditText(this).apply{setText(old);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE}
        AlertDialog.Builder(this).setTitle("Edit and resend").setMessage("Later messages in this chat will be replaced.").setView(field).setNegativeButton("Cancel",null).setPositiveButton("Resend"){_,_->val q=field.text.toString().trim();if(q.isNotBlank()){ChatStore.truncate(c,i);input.setText(q);submit()}}.show()
    }
    private fun drawer() {
        if(!canChange())return
        val layout=col().apply{setPadding(dp(16),dp(12),dp(16),dp(12))}
        val query=EditText(this).apply{hint="Search conversations";isSingleLine=true};layout.addView(query)
        val list=col();val sc=ScrollView(this).apply{addView(list)};layout.addView(sc,LinearLayout.LayoutParams(-1,dp(360)))
        val dlg=AlertDialog.Builder(this).setTitle("Conversations").setView(layout).setNegativeButton("Close",null).create()
        fun refresh(q:String) {
            list.removeAllViews()
            for(c in ChatStore.chats.sortedByDescending{it.pinned}) {
                if(q.isNotBlank()&&!c.title.contains(q,true)&&!c.messages.toString().contains(q,true))continue
                val r=row();val title=label((if(c.pinned)"★ " else "")+c.title,16f).apply{setOnClickListener{ChatStore.select(c.id);dlg.dismiss();input.text.clear();render()};setTextIsSelectable(false);setPadding(0,dp(12),0,dp(12))}
                r.addView(title,LinearLayout.LayoutParams(0,-2,1f));addAction(r,"⋯"){dlg.dismiss();chatOptions(c)};list.addView(r)
            }
        }
        query.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){refresh(s.toString())};override fun afterTextChanged(s:android.text.Editable?){} })
        layout.addView(action("New chat"){ChatStore.newChat();dlg.dismiss();input.text.clear();render()});gap(layout,6)
        layout.addView(action("Incognito chat"){ChatStore.newChat(true);dlg.dismiss();input.text.clear();render()})
        refresh("");dlg.show()
    }
    private fun chatOptions(c:ChatStore.Conversation) {
        val names=arrayOf("Open","Rename",if(c.pinned)"Unpin" else "Pin","Export / share","Delete")
        AlertDialog.Builder(this).setTitle(c.title).setItems(names){_,i->when(i){
            0->{ChatStore.select(c.id);render()}
            1->{val e=EditText(this).apply{setText(c.title)};AlertDialog.Builder(this).setTitle("Rename").setView(e).setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->c.title=e.text.toString().trim().ifBlank{"New chat"};ChatStore.save();render()}.show()}
            2->{c.pinned=!c.pinned;ChatStore.save();render()}
            3->share(export(c))
            4->AlertDialog.Builder(this).setMessage("Delete this conversation?").setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->ChatStore.delete(c.id);render()}.show()
        }}.show()
    }
    private fun export(c:ChatStore.Conversation):String {val out=StringBuilder(c.title+"\n\n");for(i in 0 until c.messages.length()){val m=c.messages.getJSONObject(i);out.append(m.optString("role")).append(":\n").append(m.optString("content")).append("\n\n");val sources=m.optJSONArray("sources");if(sources!=null)for(k in 0 until sources.length())out.append(sources.getJSONObject(k).optString("url")).append("\n")};return out.toString()}
    private fun copy(s:String){(getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Techwadh AI",s));toast("Copied")}
    private fun share(s:String){startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,s),"Share"))}
    private fun speak(s:String){if(!ttsReady){toast("Speech engine is not ready");return};val engine=tts ?: return;if(engine.isSpeaking)engine.stop() else {for((i,part) in s.chunked(3000).withIndex())engine.speak(part,if(i==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,"read"+i)}}
    private fun voice(){try{startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT,"Ask Techwadh AI"),51)}catch(e:Exception){toast("No compatible speech recognition app installed")}}
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==51&&resultCode==RESULT_OK){val t=data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return;input.append(t)}}
    private fun settings() {
        val v=col().apply{setPadding(dp(16),dp(12),dp(16),dp(12))}
        val dlg=AlertDialog.Builder(this).setTitle("Settings").setView(ScrollView(this).apply{addView(v)}).setPositiveButton("Done",null).create()
        fun item(s:String,run:()->Unit){v.addView(action(s){dlg.dismiss();run()});gap(v,6)}
        item("Manage API keys"){keysDialog()};item("Test API connections"){testKeys()};item("Default AI model"){modelDialog()}
        item("Custom instructions"){textSetting("instructions","Custom instructions","")}
        item("Theme · "+(prefs.getString("palette","Saffron") ?: "Saffron")){choose("palette","Light appearance",arrayOf("Saffron","Cream","Warm white")){buildUi()}}
        item("Font size · "+font.toInt()){chooseInt("font","Font size",arrayOf(14,16,18,20),16){buildUi()}}
        item("Maximum output tokens"){chooseInt("tokens","Maximum output tokens",arrayOf(1024,2048,4096,8192),2048){}}
        item("Temperature"){val values=arrayOf("0.1","0.3","0.7","1.0");AlertDialog.Builder(this).setTitle("Temperature").setItems(values){_,i->prefs.edit().putFloat("temperature",values[i].toFloat()).apply()}.show()}
        for((k,title,default) in listOf(Triple("deep_default","Deep Think by default",false),Triple("background","Continue when minimized",true),Triple("notify","Completion notifications",true),Triple("haptic","Haptic feedback",true))) {
            v.addView(Switch(this).apply{text=title;isChecked=prefs.getBoolean(k,default);setOnCheckedChangeListener{_,b->prefs.edit().putBoolean(k,b).apply();if(k=="deep_default"){deep=b;updateProgress()}}})
        }
        item("Export current chat"){share(export(active()))}
        item("About & privacy"){AlertDialog.Builder(this).setTitle("Techwadh AI").setMessage("Native Android · Light saffron\nKeys encrypted with Android Keystore. Regular chats are stored locally. Incognito chats are not saved locally, but API providers receive requests. Background work is subject to Android limits.").setPositiveButton("OK",null).show()}
        dlg.show()
    }
    private fun choose(k:String,title:String,values:Array<String>,done:()->Unit){AlertDialog.Builder(this).setTitle(title).setItems(values){_,i->prefs.edit().putString(k,values[i]).apply();done()}.show()}
    private fun chooseInt(k:String,title:String,values:Array<Int>,default:Int,done:()->Unit){val current=prefs.getInt(k,default);AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(values.map{it.toString()}.toTypedArray(),values.indexOf(current)){d,i->prefs.edit().putInt(k,values[i]).apply();d.dismiss();done()}.setNegativeButton("Cancel",null).show()}
    private fun textSetting(k:String,title:String,default:String){val e=EditText(this).apply{setText(prefs.getString(k,default));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE};AlertDialog.Builder(this).setTitle(title).setView(e).setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->prefs.edit().putString(k,e.text.toString()).apply()}.show()}
    private fun modelDialog(){if(!canChange())return;val field=EditText(this).apply{setText(model);isSingleLine=true};AlertDialog.Builder(this).setTitle("NVIDIA model ID").setMessage("Use a chat-capable model ID from your NVIDIA API catalog. Ultra supports Fast / Deep; other models may behave differently.").setView(field).setNegativeButton("Cancel",null).setNeutralButton("Ultra"){_,_->prefs.edit().remove("model").apply();render()}.setPositiveButton("Save"){_,_->val m=field.text.toString().trim();if(m.isNotBlank()){prefs.edit().putString("model",m).apply();render()}}.show()}
    private fun testKeys(){val n=readKey("nvidia");val t=readKey("tavily");val selected=model;toast("Testing API connections…");worker.execute{
        fun test(url:String,key:String,payload:JSONObject):String {
            if(key.isBlank())return "Not configured"
            return runCatching {val c=URL(url).openConnection() as HttpURLConnection;try{c.requestMethod="POST";c.instanceFollowRedirects=false;c.connectTimeout=15000;c.readTimeout=45000;c.doOutput=true;c.setRequestProperty("Authorization","Bearer "+key);c.setRequestProperty("Content-Type","application/json");c.outputStream.use{it.write(payload.toString().toByteArray())};val status=c.responseCode;if(status in 200..299)"Connected" else "HTTP "+status}finally{c.disconnect()}}.getOrDefault("Network error")
        }
        val p=JSONObject().put("model",selected).put("messages",JSONArray().put(JSONObject().put("role","user").put("content","Say OK"))).put("max_tokens",32).put("stream",false)
        if(selected.startsWith("nvidia/nemotron-3"))p.put("chat_template_kwargs",JSONObject().put("enable_thinking",false))
        val a=test("https://integrate.api.nvidia.com/v1/chat/completions",n,p)
        val b=test("https://api.tavily.com/search",t,JSONObject().put("query","Android").put("max_results",1))
        runOnUiThread{if(!isDestroyed)AlertDialog.Builder(this).setTitle("API connection test").setMessage("NVIDIA: "+a+"\nTavily: "+b+"\nTests consume API quota.").setPositiveButton("OK",null).show()}
    }}
    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("techwadh_ai_keys", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("techwadh_ai_keys", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun encrypt(value: String): String {
        if (value.isBlank()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
    fun readKey(name: String): String = runCatching {
        val parts = (prefs.getString(name, "") ?: "").split(":")
        if (parts.size != 2) "" else Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
        }
    }.getOrDefault("")

    private fun keysDialog() {
        val v=col().apply{setPadding(dp(20),dp(8),dp(20),dp(8))}
        fun field(h:String,k:String)=EditText(this).apply{hint=h;inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;setText(readKey(k));v.addView(this)}
        val n=field("NVIDIA API key","nvidia");val t=field("Tavily API key (optional)","tavily")
        val dialog=AlertDialog.Builder(this).setTitle("Your API keys").setMessage("Encrypted locally. Requests go directly to providers.").setView(v).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create()
        dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{runCatching{prefs.edit().putString("nvidia",encrypt(n.text.toString().trim())).putString("tavily",encrypt(t.text.toString().trim())).apply()}.onSuccess{dialog.dismiss();toast("Keys saved")}.onFailure{toast("Could not save keys securely")}}
    }
    override fun onStop(){super.onStop();if(!prefs.getBoolean("background",true))ChatRuntime.stop()}
    override fun onDestroy(){clock.removeCallbacks(tick);worker.shutdownNow();tts?.stop();tts?.shutdown();super.onDestroy()}
}
