package com.sami.tempmail;
import android.app.*;import android.content.*;import android.graphics.*;import android.graphics.drawable.*;
import android.net.Uri;import android.os.*;import android.text.*;import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;import android.view.*;import android.view.animation.*;
import android.webkit.*;import android.widget.*;
import org.json.*;
import java.io.*;import java.net.*;import java.text.*;import java.util.*;import java.util.regex.*;

public class MainActivity extends Activity{
 static final String API="https://api.guerrillamail.com/ajax.php";
 static final int BLUE=0xFF007AFF,GREY=0xFF8E8E93,BG=0xFFF2F2F7;
 Typeface font; SharedPreferences sp; Handler h=new Handler(Looper.getMainLooper());
 String addr="",sid=""; LinearLayout root,listBox; TextView addrTv,statusTv;
 JSONArray mails=new JSONArray(); boolean loading=false;
 int dp(int v){return (int)(v*getResources().getDisplayMetrics().density);}
 GradientDrawable card(int c,int r){GradientDrawable g=new GradientDrawable();g.setColor(c);g.setCornerRadius(dp(r));return g;}
 TextView tv(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setTypeface(font,bold?Typeface.BOLD:Typeface.NORMAL);return t;}
 Button btn(String s,boolean primary){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTypeface(font,Typeface.BOLD);b.setTextSize(15);
  b.setTextColor(primary?Color.WHITE:BLUE);b.setBackground(card(primary?BLUE:0xFFE8F1FF,14));b.setPadding(dp(18),dp(10),dp(18),dp(10));
  b.setOnTouchListener((v,e)->{if(e.getAction()==MotionEvent.ACTION_DOWN)v.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start();
   if(e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL)v.animate().scaleX(1).scaleY(1).setDuration(160).setInterpolator(new OvershootInterpolator(2)).start();return false;});
  return b;}
 void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
 void copy(String s){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("mail",s));toast("Copied: "+s);}

 protected void onCreate(Bundle b){super.onCreate(b);
  try{font=Typeface.createFromAsset(getAssets(),"Inter-Variable.ttf");}catch(Exception e){font=Typeface.DEFAULT;}
  sp=getSharedPreferences("tm",MODE_PRIVATE);addr=sp.getString("addr","");sid=sp.getString("sid","");
  showHome();
  if(addr.isEmpty()||sid.isEmpty())generate(false);else{addrTv.setText(addr);refresh();}
  h.postDelayed(new Runnable(){public void run(){if(!sid.isEmpty())refresh();h.postDelayed(this,10000);}},10000);
 }
 void showHome(){
  ScrollView sv=new ScrollView(this);sv.setBackgroundColor(BG);
  root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(20),dp(28),dp(20),dp(28));
  sv.addView(root);setContentView(sv);
  root.addView(tv("SAMi Temp Mail",30,Color.BLACK,true));
  TextView sub=tv("Auto-generated disposable email. Use it to sign up on sites, verification mail arrives here. Address lasts about 1 hour. Some sites block temp-mail domains.",13,GREY,false);
  sub.setPadding(0,dp(6),0,dp(18));root.addView(sub);
  LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);c.setBackground(card(Color.WHITE,20));c.setPadding(dp(18),dp(18),dp(18),dp(18));c.setElevation(dp(2));
  c.addView(tv("YOUR EMAIL ADDRESS",11,GREY,true));
  addrTv=tv(addr.isEmpty()?"Generating...":addr,19,Color.BLACK,true);addrTv.setPadding(0,dp(8),0,dp(14));addrTv.setTextIsSelectable(true);c.addView(addrTv);
  LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
  Button cp=btn("Copy",true);cp.setOnClickListener(v->{if(!addr.isEmpty())copy(addr);});
  Button nw=btn("New Address",false);nw.setOnClickListener(v->generate(true));
  Button cu=btn("Custom",false);cu.setOnClickListener(v->customDialog());
  row.addView(cp);Space s1=new Space(this);s1.setMinimumWidth(dp(10));row.addView(s1);row.addView(nw);
  Space s2=new Space(this);s2.setMinimumWidth(dp(10));row.addView(s2);row.addView(cu);c.addView(row);root.addView(c);
  LinearLayout hr=new LinearLayout(this);hr.setOrientation(LinearLayout.HORIZONTAL);hr.setGravity(Gravity.CENTER_VERTICAL);hr.setPadding(0,dp(24),0,dp(10));
  TextView it=tv("Inbox",22,Color.BLACK,true);hr.addView(it,new LinearLayout.LayoutParams(0,-2,1));
  Button rf=btn("Refresh",false);rf.setOnClickListener(v->refresh());hr.addView(rf);root.addView(hr);
  statusTv=tv("",12,GREY,false);root.addView(statusTv);
  listBox=new LinearLayout(this);listBox.setOrientation(LinearLayout.VERTICAL);listBox.setPadding(0,dp(8),0,0);root.addView(listBox);
  renderList();
  root.setAlpha(0);root.setTranslationY(dp(16));root.animate().alpha(1).translationY(0).setDuration(350).start();
 }
 void customDialog(){
  EditText et=new EditText(this);et.setHint("username");et.setSingleLine(true);
  new AlertDialog.Builder(this).setTitle("Custom username").setMessage("Your address becomes username@domain").setView(et)
   .setPositiveButton("Set",(d,w)->{String u=et.getText().toString().trim().replaceAll("[^A-Za-z0-9._-]","");
     if(u.isEmpty()){toast("Enter a username");return;}
     api("f=set_email_user&email_user="+URLEncoder.encode(u),o->{addr=o.optString("email_addr",addr);sid=o.optString("sid_token",sid);save();addrTv.setText(addr);toast("Address updated");refresh();});})
   .setNegativeButton("Cancel",null).show();
 }
 void save(){sp.edit().putString("addr",addr).putString("sid",sid).apply();}
 void generate(boolean fresh){
  statusTv.setText("Generating address...");
  Runnable go=()->api("f=get_email_address",o->{addr=o.optString("email_addr");sid=o.optString("sid_token");save();
    addrTv.setText(addr);statusTv.setText("New address ready");mails=new JSONArray();renderList();refresh();});
  if(fresh&&!sid.isEmpty())api("f=forget_me&sid_token="+sid,o->go.run());else go.run();
 }
 void refresh(){
  if(sid.isEmpty()||loading)return;loading=true;statusTv.setText("Checking inbox...");
  api("f=check_email&seq=0&sid_token="+sid,o->{loading=false;
    JSONArray l=o.optJSONArray("list");mails=l==null?new JSONArray():l;
    statusTv.setText(mails.length()==0?"No mail yet. Auto-checks every 10 seconds.":mails.length()+" mail(s) - updated "+new SimpleDateFormat("h:mm a",Locale.US).format(new Date()));
    renderList();});
 }
 void renderList(){
  if(listBox==null)return;listBox.removeAllViews();
  if(mails.length()==0){LinearLayout e=new LinearLayout(this);e.setOrientation(LinearLayout.VERTICAL);e.setGravity(Gravity.CENTER);
    e.setBackground(card(Color.WHITE,20));e.setPadding(dp(20),dp(36),dp(20),dp(36));
    e.addView(tv("No mail yet",17,Color.BLACK,true));
    TextView t=tv("Copy your address, sign up on a site,\nverification mail will appear here.",13,GREY,false);t.setGravity(Gravity.CENTER);t.setPadding(0,dp(8),0,0);e.addView(t);
    listBox.addView(e);return;}
  for(int i=0;i<mails.length();i++){JSONObject m=mails.optJSONObject(i);if(m==null)continue;
   boolean unread=m.optInt("mail_read",0)==0;
   LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);c.setBackground(card(Color.WHITE,16));
   c.setPadding(dp(16),dp(14),dp(16),dp(14));c.setElevation(dp(1));
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);c.setLayoutParams(lp);
   LinearLayout top=new LinearLayout(this);top.setOrientation(LinearLayout.HORIZONTAL);
   if(unread){View dot=new View(this);dot.setBackground(card(BLUE,5));LinearLayout.LayoutParams dl=new LinearLayout.LayoutParams(dp(9),dp(9));dl.setMargins(0,dp(6),dp(8),0);top.addView(dot,dl);}
   top.addView(tv(m.optString("mail_from"),14,Color.BLACK,unread),new LinearLayout.LayoutParams(0,-2,1));
   long ts=m.optLong("mail_timestamp")*1000;
   top.addView(tv(new SimpleDateFormat("h:mm a",Locale.US).format(new Date(ts)),12,GREY,false));c.addView(top);
   TextView subj=tv(m.optString("mail_subject","(no subject)"),15,Color.BLACK,unread);subj.setPadding(0,dp(4),0,0);c.addView(subj);
   String ex=m.optString("mail_excerpt");if(!ex.isEmpty()){TextView e2=tv(ex,13,GREY,false);e2.setMaxLines(2);e2.setEllipsize(TextUtils.TruncateAt.END);e2.setPadding(0,dp(3),0,0);c.addView(e2);}
   String id=m.optString("mail_id");c.setOnClickListener(v->openMail(id));
   c.setAlpha(0);c.setTranslationY(dp(12));c.animate().alpha(1).translationY(0).setDuration(300).setStartDelay(i*50L).start();
   listBox.addView(c);}
 }
 void openMail(String id){
  statusTv.setText("Opening mail...");
  api("f=fetch_email&email_id="+id+"&sid_token="+sid,o->{
   String body=o.optString("mail_body","");
   ScrollView sv=new ScrollView(this);sv.setBackgroundColor(Color.WHITE);
   LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.VERTICAL);r.setPadding(dp(20),dp(24),dp(20),dp(24));sv.addView(r);
   Button back=btn("< Inbox",false);back.setOnClickListener(v->{showHome();refresh();});
   LinearLayout br=new LinearLayout(this);br.addView(back);r.addView(br);
   TextView subj=tv(o.optString("mail_subject","(no subject)"),22,Color.BLACK,true);subj.setPadding(0,dp(16),0,dp(6));r.addView(subj);
   r.addView(tv("From: "+o.optString("mail_from"),13,GREY,false));
   String text=stripHtml(body);
   Matcher cm=Pattern.compile("(?<!\\d)(\\d{4,8})(?!\\d)").matcher(text);
   if(cm.find()){String code=cm.group(1);
    LinearLayout chip=new LinearLayout(this);chip.setOrientation(LinearLayout.HORIZONTAL);chip.setGravity(Gravity.CENTER_VERTICAL);
    chip.setBackground(card(0xFFE8F1FF,16));chip.setPadding(dp(16),dp(14),dp(16),dp(14));
    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(16),0,0);chip.setLayoutParams(lp);
    chip.addView(tv("Code: "+code,22,BLUE,true),new LinearLayout.LayoutParams(0,-2,1));
    Button cb=btn("Copy",true);cb.setOnClickListener(v->copy(code));chip.addView(cb);r.addView(chip);}
   WebView wv=new WebView(this);wv.getSettings().setJavaScriptEnabled(false);
   wv.setWebViewClient(new WebViewClient(){public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest q){
     try{startActivity(new Intent(Intent.ACTION_VIEW,q.getUrl()));}catch(Exception e){}return true;}});
   LinearLayout.LayoutParams wl=new LinearLayout.LayoutParams(-1,dp(520));wl.setMargins(0,dp(16),0,0);wv.setLayoutParams(wl);
   wv.loadDataWithBaseURL(null,"<meta name=viewport content='width=device-width,initial-scale=1'><style>body{font-family:sans-serif;font-size:15px;color:#111;line-height:1.5;word-wrap:break-word}img{max-width:100%}</style>"+body,"text/html","utf-8",null);
   r.addView(wv);
   setContentView(sv);r.setAlpha(0);r.animate().alpha(1).setDuration(300).start();
  });
 }
 String stripHtml(String s){return s.replaceAll("(?is)<script.*?</script>"," ").replaceAll("(?is)<style.*?</style>"," ")
   .replaceAll("<[^>]+>"," ").replace("&nbsp;"," ").replace("&amp;","&").replaceAll("\\s+"," ");}
 interface Cb{void ok(JSONObject o);}
 void api(String q,Cb cb){
  new Thread(()->{try{
    HttpURLConnection c=(HttpURLConnection)new URL(API+"?"+q).openConnection();
    c.setConnectTimeout(15000);c.setReadTimeout(15000);c.setRequestProperty("User-Agent","SAMiTempMail/1.0");
    BufferedReader br=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"));
    StringBuilder sb=new StringBuilder();String l;while((l=br.readLine())!=null)sb.append(l);
    JSONObject o=new JSONObject(sb.toString());h.post(()->cb.ok(o));
   }catch(Exception e){h.post(()->{loading=false;if(statusTv!=null)statusTv.setText("Network error. Tap Refresh to retry.");toast("Network error, try again");});}}).start();
 }
 public void onBackPressed(){showHome();refresh();}
}
