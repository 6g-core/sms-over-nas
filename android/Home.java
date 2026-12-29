package lab.smsnas;
import android.app.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.telephony.*;
import org.json.*;
import java.util.*;
import java.io.*;
public class Home extends Activity {
 static final int INK=0xff10293e,MUTE=0xff546c80,TEAL=0xff006d60,MINT=0xff80f3ce,PALE=0xffe2f7f0,BG=0xfff1f5f8,WHITE=0xffffffff,AMBER=0xffa45a1a;
 SharedPreferences p;LinearLayout root,content,nav;ScrollView sc;Handler h=new Handler(Looper.getMainLooper());
 int tab;boolean online,busy;String ip,why,fingerprint="";
 PingPanel panel;String[] sections={"总览","发现","Ping","能力","记录"};
 int u(float i){return Math.round(i*getResources().getDisplayMetrics().density);}
 LinearLayout row(boolean vertical){LinearLayout x=new LinearLayout(this);x.setOrientation(vertical?1:0);x.setBaselineAligned(false);x.setGravity(Gravity.CENTER_VERTICAL);return x;}
 LinearLayout.LayoutParams lp(int w,int height){return new LinearLayout.LayoutParams(w,height);}
 GradientDrawable bg(int color,int r){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(u(r));return d;}
 void pad(View x,int a,int b){x.setPadding(u(a),u(b),u(a),u(b));}
 void space(LinearLayout l,int n){l.addView(new Space(this),l.getOrientation()==1?1:u(n),l.getOrientation()==1?u(n):1);}
 TextView label(LinearLayout l,String s,int z,int col,boolean bold){
  TextView t=new TextView(this);t.setText(s);t.setTextSize(z);t.setTextColor(col);
  t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",0));t.setLineSpacing(u(2),1f);t.setGravity(Gravity.CENTER_VERTICAL);
  t.setIncludeFontPadding(false);if(l!=null){boolean center=l.getOrientation()==1&&(l.getGravity()&7)==Gravity.CENTER_HORIZONTAL;if(center)t.setGravity(Gravity.CENTER);l.addView(t,lp(l.getOrientation()==1?-1:-2,-2));}return t;
 }
 TextView pill(LinearLayout l,String s,int fg,int fill){
  TextView t=label(l,s,12,fg,true);pad(t,10,5);t.setGravity(Gravity.CENTER);t.setBackground(bg(fill,25));return t;
 }
 void weight(LinearLayout l,View x){l.addView(x,new LinearLayout.LayoutParams(0,-2,1));}
 LinearLayout block(){
  space(content,12);LinearLayout card=row(true);card.setBackground(bg(WHITE,19));pad(card,17,15);content.addView(card,-1,-2);return card;
 }
 void heading(LinearLayout l,String title,String meta){
  LinearLayout a=row(false);l.addView(a,-1,-2);weight(a,label(null,title,17,INK,true));label(a,meta,12,MUTE,false);space(l,9);
 }
 void text(LinearLayout l,String value){TextView t=label(l,value,13,MUTE,false);t.setTextIsSelectable(true);}
 void detail(LinearLayout l,String k,String v){
  LinearLayout a=row(false);l.addView(a,-1,-2);pad(a,0,5);label(a,k,13,MUTE,false);TextView t=label(null,v,13,INK,true);t.setGravity(Gravity.RIGHT);t.setTextIsSelectable(true);weight(a,t);
 }
 TextView action(String s,String op,boolean main){
  TextView t=label(null,s,main?16:14,main?INK:TEAL,true);t.setGravity(Gravity.CENTER);t.setMinHeight(u(main?49:44));t.setBackground(bg(main?MINT:PALE,14));
  boolean enabled=online&&!busy;
  t.setEnabled(enabled);t.setAlpha(enabled?1:.54f);t.setOnClickListener(v->{if(op.equals("setup")&&tab==0)go(1);Flow.start(this,op);refresh(true);});return t;
 }
 void link(LinearLayout l,String name,String data){
  TextView t=label(l,name+"    ›",14,TEAL,true);pad(t,0,10);t.setMinHeight(u(43));t.setGravity(Gravity.CENTER_VERTICAL);
  t.setOnClickListener(v->{String body=data;try{body=new JSONObject(data).toString(2);}catch(Exception ignored){}
   TextView d=label(null,body,13,INK,false);d.setTypeface(Typeface.MONOSPACE);d.setTextIsSelectable(true);pad(d,18,12);
   ScrollView s=new ScrollView(this);s.addView(d);new AlertDialog.Builder(this).setTitle(name).setView(s).setPositiveButton("关闭",null).show();});
 }
 String val(String k){return p.getString(k,"");}
 JSONObject json(String k){try{return new JSONObject(val(k));}catch(Exception x){return new JSONObject();}}
 String group(){return json("config").optString("group_id");}
 boolean solo(){return !group().isEmpty()&&val("member").isEmpty();}
 boolean active(){return Badge.state(p,online,ip)==LinkState.ACN;}
 boolean sameIP(){try{return ip.equals(json("config").getJSONObject("members").getJSONObject(val("did")).getString("agent_ip"));}catch(Exception e){return false;}}
 String memberName(){try{return json("config").getJSONObject("members").getJSONObject(val("member")).getString("agent_name");}catch(Exception e){return "待发现";}}
 String peer(){
  try{return json("config").getJSONObject("members").getJSONObject(val("member")).getString("agent_ip");}catch(Exception e){return "待分配";}
 }
 String state(){return !online?"等待实验网":solo()?"仅剩本机":active()?"组网已确认":!group().isEmpty()?(online&&sameIP()?"已接收配置":"已有历史配置"):p.getBoolean("published",false)?(val("selected").isEmpty()?"等待选择设备":"已选择设备，待组网"):"准备接入";}
 String shortid(String s){if(s.startsWith("did:udid:agent."))s=s.substring(15);return s.length()>24?s.substring(0,10)+"…"+s.substring(s.length()-12):s;}
 void hero(){
  LinearLayout c=block();c.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff102640,0xff10484d}));
  ((GradientDrawable)c.getBackground()).setCornerRadius(u(23));pad(c,19,18);
  LinearLayout line=row(false);c.addView(line,-1,-2);weight(line,label(null,online?"5G SA   /   001 · 02":"ACN   /   SIM 2",12,MINT,true));
  pill(line,!p.getBoolean("published",false)?"待发布名片":p.getBoolean("auto",true)?"自动接受":"自动接受已关",MINT,0x253affbe).setOnClickListener(v->go(1));
  label(c,busy?Flow.title(val("op"))+"中":state(),25,WHITE,true);
  space(c,8);c.addView(new Topology(this),-1,u(83));
  LinearLayout ids=row(false);c.addView(ids,-1,-2);
  for(String s:new String[]{"C6","free6GC",memberName()}){LinearLayout item=row(true);item.setGravity(Gravity.CENTER);
   TextView who=label(item,s,14,WHITE,true);who.setSingleLine(true);who.setEllipsize(android.text.TextUtils.TruncateAt.END);label(item,s.equals("C6")?ip:s.equals("free6GC")?"001 / 02":peer(),11,0xffc9e1e3,false);weight(ids,item);}
  space(c,16);c.addView(action(busy?"已提交 "+p.getInt("progress",0)+" / "+p.getInt("parts",1)+" 片   ·   等待回复":p.getBoolean("published",false)?"发现设备    →":"注册并发现设备    →","setup",true),-1,-2);
  if(!online){space(c,9);label(c,why,12,0xffffdcac,false);}
 }
 String phase(){
  int ack=p.getInt("confirmed",0),n=p.getInt("parts",1);
  if(ack<n)return "发送中 · 已确认 "+ack+" / "+n+" 片";
  if(!"group".equals(val("op")))return "已发送 · 等待核心网回复";
  return p.getLong("configTime",0)>=p.getLong("started",0)?"已收到配置 · 等待组网确认":"邀请已提交 · 等待对端应答";
 }
 void result(){
  if(!val("last").isEmpty()&&(tab==0||tab==1||busy||tab==3&&Arrays.asList("ability","publish","register","deregister","sendIntent","deleteIntent").contains(val("op"))||tab==4&&"probe".equals(val("op")))){
   space(content,10);String last=val("last");
   if(busy)last=phase()+" · "+Math.max(0,(System.currentTimeMillis()-p.getLong("started",0))/1000)+" 秒";
   if(last.equals("N-0F 拒绝 · 原因 4 · 字段 2"))last="组网失败 · 对端应答超时，请检查对端连接后重试 · N-0F";
   boolean err=last.matches(".*(拒绝|超时|失败|未发送|未确认).*");TextView t=label(content,last,13,err?AMBER:TEAL,true);t.setGravity(Gravity.CENTER);pad(t,4,2);
  }
 }
 void summary(){
  hero();result();
  LinearLayout b=block();heading(b,"接入进度","SIM 2");
  LinearLayout stages=row(false);b.addView(stages,-1,-2);int idx=0;
  for(String k:new String[]{"did","vc1","published","config"}){
   boolean ok=p.contains(k);LinearLayout a=row(true);a.setGravity(Gravity.CENTER);weight(stages,a);
   TextView dot=label(a,ok?"✓":"0"+(idx+1),14,ok?TEAL:MUTE,true);dot.setBackground(bg(ok?PALE:BG,16));dot.setGravity(Gravity.CENTER);dot.setLayoutParams(lp(u(32),u(32)));space(a,4);
   label(a,new String[]{"身份","能力","名片","组配置"}[idx++],13,ok?INK:MUTE,true);
   a.setOnClickListener(v->go(k.equals("config")?1:3));
  }
  if(!group().isEmpty()){space(b,16);groupTools(b);}
  b=block();heading(b,"短信承载","SMS over NAS");
  LinearLayout metrics=row(false);b.addView(metrics,-1,-2);
  for(String[] e:new String[][]{{"125 B","每片净载荷"},{""+p.getInt("sms",0),"收发片数"},{""+p.getInt("saved",0),"节省片数"}}){
   LinearLayout a=row(true);a.setGravity(Gravity.CENTER);weight(metrics,a);label(a,e[0],22,INK,true);label(a,e[1],12,MUTE,false);}
  space(b,11);text(b,"按完整消息计算，自启用压缩后累计。");
  b=block();heading(b,"最近传输","zlib 自适应");text(b,p.getString("up","尚无上行"));text(b,p.getString("down","尚无下行"));b.setOnClickListener(v->go(4));
 }
 void groupTools(LinearLayout b){
   LinearLayout tools=row(false);b.addView(tools,-1,-2);
   TextView q=action("Ping 测试","",false);q.setOnClickListener(v->go(2));q.setEnabled(true);q.setAlpha(1);weight(tools,q);
   final String id=group();final long version=json("config").optLong("group_version");
   boolean owner=id.equals(val("active"));
   space(tools,9);TextView end=action("解散网络","dissolve",false);weight(tools,end);
   end.setTextColor(0xffad323a);end.setBackground(bg(0xffffedef,14));
   if(!owner){end.setEnabled(false);end.setAlpha(.52f);}
   end.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("解散这个网络？")
    .setMessage(solo()?"将移除这个只剩本机的私有组。设备身份、名片和消息记录会保留。":"将撤销与 "+memberName()+" 的组网授权，移除私有组并通知双方。设备身份、名片和消息记录会保留。")
    .setNegativeButton("取消",null).setPositiveButton("确认解散",(d,w)->{
     if(!id.equals(group())||version!=json("config").optLong("group_version")){Toast.makeText(this,"组配置已变化，请重新确认",Toast.LENGTH_LONG).show();return;}
     Flow.start(this,"dissolve");refresh(true);
    }).show());
   space(b,8);if(!owner)text(b,"只有创建此组的设备可以解散网络。");
 }
 void network(){
  LinearLayout b=block();heading(b,"按技能发现","ACF   /   本网");
  LinearLayout opts=row(false);b.addView(opts,-1,-2);
  for(String preset:new String[]{"patrol","custom"}){
   boolean dog=preset.equals("patrol");String skill=p.getString("search","patrol");boolean selected=dog==skill.equals("patrol");
   TextView v=label(null,dog?"机器狗 · 巡检":selected?skill:"其他技能",14,selected?WHITE:MUTE,true);v.setMinHeight(u(42));v.setGravity(Gravity.CENTER);v.setBackground(bg(selected?TEAL:BG,12));v.setEnabled(!busy);
   v.setOnClickListener(view->{if(dog){p.edit().putString("search","patrol").apply();refresh(true);}else inputSkill();});
   if(!dog)space(opts,7);weight(opts,v);
  }
  space(b,11);b.addView(action(busy?Flow.title(val("op"))+" · "+p.getInt("progress",0)+" / "+p.getInt("parts",1):p.getBoolean("published",false)?"发现设备":"注册并发现","setup",true),-1,-2);
  result();
  JSONArray found=json("discovery").optJSONArray("result");
  if(found!=null&&val("skill").equals(p.getString("search","patrol"))){
   b=block();heading(b,"发现结果  "+found.length(),Messages.time(p.getLong("discovered",0),false));
   if(found.length()==0)text(b,"没有发布此技能的其他设备。可以更换技能再试。");
   for(int i=0;i<found.length();i++)try{
    JSONObject item=found.getJSONObject(i),card=item.getJSONObject("agent_card");String aid=card.getString("agent_id");
    boolean selected=aid.equals(val("selected"));boolean current=aid.equals(val("member"))&&active();
    String name=card.optString("agent_name","patrol".equals(val("skill"))?"巡检机器狗":val("skill"));
    LinearLayout box=row(true);box.setBackground(bg(selected?PALE:BG,14));pad(box,13,13);b.addView(box,-1,-2);
    LinearLayout line=row(false);box.addView(line,-1,-2);weight(line,label(null,name,16,INK,true));pill(line,selected?"✓ 已选择":"选择",TEAL,WHITE);
    space(box,5);label(box,shortid(aid),13,MUTE,false);space(box,5);label(box,"技能  "+card.optJSONArray("skills").join("  ").replace("\"","")+"    ·    优先级 "+item.optInt("priority"),12,TEAL,true);
    box.setOnClickListener(v->{if(!busy){p.edit().putString("selected",aid).apply();refresh(true);}});
    if(selected){link(b,"查看设备名片",item.toString());b.addView(action(busy&&"group".equals(val("op"))?"组网中…":current?"重新确认组网":"与所选设备组网","group",true),-1,-2);}
    space(b,9);
   }catch(Exception ignored){text(b,"名片字段不完整");}
  }
  b=block();heading(b,"私有组",solo()?"internet  /  1 台":group().isEmpty()?"待组网":"internet  /  2 台");detail(b,"状态",state());
  if(!group().isEmpty()){
   detail(b,"组 ID",shortid(group()));detail(b,"版本",json("config").optString("group_version","—"));
   detail(b,"本机 · C6",ip);if(!solo())detail(b,memberName(),peer());link(b,"查看已签名配置",val("config"));
   groupTools(b);
  }
  Switch sw=new Switch(this);sw.setText("自动接受组网邀请");sw.setTextColor(INK);sw.setTextSize(14);sw.setMinHeight(u(46));sw.setChecked(p.getBoolean("auto",true));
  sw.setOnCheckedChangeListener((v,x)->{p.edit().putBoolean("auto",x).apply();PairingService.update(this);refresh(true);});b.addView(sw,-1,-2);
  text(b,"仅在实验小区接受发给本机的邀请。组配置由 ACF 签名。");
  if(p.contains("invitation"))link(b,"最近邀请",val("invitation"));
 }
 void inputSkill(){
  EditText e=new EditText(this);e.setHint("技能名称");e.setSingleLine();
  new AlertDialog.Builder(this).setTitle("按技能查找").setView(e).setPositiveButton("确定",(d,w)->{
   String k=e.getText().toString().trim();if(!k.isEmpty()&&k.length()<=64){p.edit().putString("search",k).apply();refresh(true);}
  }).setNegativeButton("取消",null).show();
 }
 void capability(){
  LinearLayout status=block();heading(status,"状态栏标识","SIM 2");
  Switch badge=new Switch(this);badge.setText("显示实验网与 ACN 状态");badge.setTextColor(INK);badge.setMinHeight(u(46));
  badge.setChecked(p.getBoolean("statusBadge",true));status.addView(badge,-1,-2);
  badge.setOnCheckedChangeListener((v,x)->{p.edit().putBoolean("statusBadge",x).apply();PairingService.update(this);refresh(true);});
  text(status,"6G 是 001/02 的实验标识，实际承载为 5G SA。组网确认后显示三节点图标。");
  if(checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)text(status,"请在系统设置中开启通知权限。");
  boolean registered=p.contains("did");
  LinearLayout b=block();heading(b,"设备身份",registered?"ACN   /   已注册":"ACN   /   未注册");
  if(!registered){
   text(b,"使用本机密钥向 IDM 注册，取得设备身份 DID 和身份凭证 VC0。");space(b,13);
   b.addView(action("注册设备身份","register",true),-1,-2);
  }else{
   final String did=val("did");text(b,did);
   if(p.contains("vc"))link(b,"查看身份凭证 VC0",Wire.text(Flow.decode(val("vc"))));
   space(b,3);TextView off=action("设备身份去注册","deregister",false);
   off.setTextColor(0xffad323a);off.setBackground(bg(0xffffedef,14));b.addView(off,-1,-2);
   off.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("注销本机的 ACN 身份？")
    .setMessage("将撤销 "+shortid(did)+" 的身份、凭证和名片。"+(group().isEmpty()?"":"当前组网也会失效。")+"重新注册会分配新 DID。SIM 签约、5G 连接和本机消息记录保留。")
    .setNegativeButton("取消",null).setPositiveButton("确认去注册",(d,w)->{
     if(!did.equals(val("did"))||Flow.busy(this))return;
     Flow.start(this,"deregister");refresh(true);
    }).show());
  }
  result();
  if(registered){
  b=block();heading(b,"网络能力","IDM");
  if(p.contains("vc1")){text(b,json("vc1").optJSONObject("claims").optString("network_abilities","").replace("[","").replace("]","").replace("\"","").replace("agent_discovery","设备发现 · agent_discovery"));link(b,"查看能力凭证 VC1",val("vc1"));}
  b.addView(action(p.contains("vc1")?"刷新能力凭证":"获取能力凭证","ability",false),-1,-2);
  space(b,10);if(!p.getBoolean("published",false))b.addView(action("发布 Agent 名片","publish",false),-1,-2);else pill(b,"✓  名片已发布",TEAL,PALE);
  }
  b=block();heading(b,"意图策略","UC1");text(b,"回读策略决策，实验操作不会改变实际 QoS。");space(b,12);
  LinearLayout a=row(false);b.addView(a,-1,-2);weight(a,action("申请策略","sendIntent",false));space(a,8);weight(a,action("撤销策略","deleteIntent",false));
  if(p.contains("policy"))link(b,"策略回复 · "+json("policy").optString("act"),val("policy"));
  b=block();heading(b,"无线接入","NR SA");detail(b,"运营网络",online?"001 / 02":why);detail(b,"小区",online?Long.toString(Lab.NCI):"—");detail(b,"本机 IPv4",ip);
  try{SignalStrength signal=Flow.check(this).getSignalStrength();if(signal!=null)for(CellSignalStrengthNr e:signal.getCellSignalStrengths(CellSignalStrengthNr.class)){
   if(e.getSsRsrp()!=Integer.MAX_VALUE)detail(b,"SS-RSRP",e.getSsRsrp()+" dBm");
   if(e.getSsSinr()!=Integer.MAX_VALUE)detail(b,"SS-SINR",e.getSsSinr()+" dB");}}catch(Exception ignored){}
 }
 void logs(){
  LinearLayout b=block();heading(b,"ACN NAS 消息","本机 · 完整消息");
  Messages.get(this).render(this,b);
  b=block();heading(b,"链路诊断","16001  /  16002");b.addView(action("测试短信往返","probe",false),-1,-2);result();
  b=block();link(b,"查看分片与应答日志",p.getString("history","暂无记录"));
 }
 void go(int dest){tab=dest;sc.scrollTo(0,0);refresh(true);}
 void refresh(boolean force){
  if(!Flow.busy(this)&&p.contains("until"))Flow.done(this,"超时 · 未收到完整回复");
  busy=Flow.busy(this);online=true;why="";
  try{Flow.check(this);}catch(Exception e){online=false;why=e.getMessage();}
  try{ip=Flow.localIP();}catch(Exception e){ip="无地址";}
  boolean lab=online;
  if(!lab)try{Flow.lab(this,Flow.sub(this));lab=true;}catch(Exception ignored){}
  LinkState link=Badge.state(p,lab,ip);
  String key=""+tab+busy+online+ip+why+link+val("last")+p.getInt("progress",0)+val("history").hashCode()+val("ping").hashCode();
  if(busy)key+="|"+p.getInt("confirmed",0)+"|"+System.currentTimeMillis()/1000;
  if(!force&&key.equals(fingerprint))return;fingerprint=key;
  content.removeAllViews();nav.removeAllViews();
  LinearLayout title=row(false);content.addView(title,-1,-2);space(title,2);title.setMinimumHeight(u(38));
  weight(title,label(null,tab==0?"ACN 实验台":sections[tab],24,INK,true));TextView chip=pill(title,link==LinkState.ACN?"ACN 已连接":lab?"001/02":"等待注册",lab?TEAL:AMBER,lab?PALE:0xfffff0dc);
  if(lab){
   Drawable mark=getDrawable(Badge.icon(link)).mutate();mark.setTint(TEAL);mark.setBounds(0,0,u(21),u(21));
   chip.setCompoundDrawables(mark,null,null,null);chip.setCompoundDrawablePadding(u(5));
  }
  chip.setOnClickListener(v->go(3));
  if(tab==0)summary();else if(tab==1)network();else if(tab==2)panel.draw();else if(tab==3)capability();else logs();
  space(content,18);
  for(int i=0;i<5;i++){
   final int j=i;LinearLayout t=row(true);t.setGravity(Gravity.CENTER);t.setMinimumHeight(u(57));if(i==tab)t.setBackground(bg(PALE,14));
   t.addView(new Glyph(this,i,i==tab?TEAL:MUTE),u(25),u(25));label(t,sections[i],12,i==tab?TEAL:MUTE,true);
   t.setOnClickListener(v->go(j));weight(nav,t);
  }
 }
 protected void onCreate(Bundle state){
  super.onCreate(state);p=Flow.prefs(this);
  if(!p.contains("dynamic"))p.edit().putBoolean("dynamic",true).remove("active").remove("config").remove("member").remove("invitation").remove("last").remove("discovery").remove("selected").apply();panel=new PingPanel(this);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(WHITE);getWindow().getDecorView().setSystemUiVisibility(0x2010);
  root=row(true);root.setBackgroundColor(BG);sc=new ScrollView(this);sc.setVerticalScrollBarEnabled(false);content=row(true);pad(content,17,18);sc.addView(content);
  root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));nav=row(false);nav.setBackgroundColor(WHITE);pad(nav,12,6);root.addView(nav,-1,-2);setContentView(root);
  String[] perms={"android.permission.SEND_SMS","android.permission.RECEIVE_SMS","android.permission.READ_PHONE_STATE","android.permission.ACCESS_COARSE_LOCATION","android.permission.ACCESS_FINE_LOCATION","android.permission.POST_NOTIFICATIONS"};
  for(String perm:perms)if(checkSelfPermission(perm)!=0){requestPermissions(perms,1);break;}
 }
 final Runnable update=new Runnable(){public void run(){refresh(false);h.postDelayed(this,1200);}};
 public void onRequestPermissionsResult(int code,String[] perms,int[] grants){super.onRequestPermissionsResult(code,perms,grants);PairingService.update(this);}
 protected void onResume(){super.onResume();PairingService.update(this);refresh(true);h.post(update);}
 protected void onDestroy(){if(panel!=null)panel.stop();super.onDestroy();}
 protected void onPause(){h.removeCallbacks(update);super.onPause();}
 class Glyph extends View{
  Paint a=new Paint(1);int n;
  Glyph(Context c,int i,int col){super(c);n=i;a.setColor(col);a.setStyle(Paint.Style.STROKE);a.setStrokeWidth(1.8f);a.setStrokeCap(Paint.Cap.ROUND);}
  protected void onDraw(Canvas c){c.scale(getWidth()/26f,getHeight()/26f);
   if(n==0)for(int i=0;i<4;i++){int x=i%2*11+4,y=i/2*11+4;c.drawRoundRect(x,y,x+7,y+7,2,2,a);}
   if(n==1){c.drawCircle(13,6,3,a);c.drawCircle(5,19,3,a);c.drawCircle(21,19,3,a);c.drawLine(11,9,7,16,a);c.drawLine(15,9,19,16,a);c.drawLine(9,19,17,19,a);}
   if(n==2){c.drawLine(2,14,7,14,a);c.drawLine(7,14,10,5,a);c.drawLine(10,5,15,21,a);c.drawLine(15,21,18,12,a);c.drawLine(18,12,24,12,a);}
   if(n==3){c.drawCircle(13,13,9,a);c.drawCircle(13,10,3,a);c.drawArc(7,16,19,23,190,160,false,a);}
   if(n==4){c.drawCircle(13,13,9,a);c.drawLine(13,7,13,13,a);c.drawLine(13,13,17,15,a);}
  }
 }
 class Topology extends View {
  Topology(Context c){super(c);}
  protected void onDraw(Canvas c){
   float w=getWidth(),unit=w/330;c.scale(unit,unit);c.translate(0,getHeight()/unit/2-37);Paint a=new Paint(1);a.setStyle(Paint.Style.STROKE);a.setStrokeWidth(2);a.setStrokeCap(Paint.Cap.ROUND);
   for(int i=0;i<2;i++){int x=55+110*i;boolean ok=i==0?online:active();a.setColor(ok?MINT:0x78cce0ef);
    a.setPathEffect(new DashPathEffect(new float[]{4,5},0));c.drawLine(x+29,37,x+81,37,a);a.setPathEffect(null);if(ok)c.drawCircle(x+55,37,3,a);}
   for(int i=0;i<3;i++){c.save();c.translate(55+110*i,37);a.setStyle(Paint.Style.FILL);a.setColor(i==1?0x355cffe0:0x1fffffff);c.drawCircle(0,0,28,a);
    a.setStyle(Paint.Style.STROKE);a.setColor(i==1?MINT:WHITE);
    if(i==0){c.drawRoundRect(-9,-15,9,15,3,3,a);c.drawLine(-2,11,2,11,a);c.drawLine(-3,-11,3,-11,a);}
    if(i==1){for(int j=-1;j<=1;j++){int y=j*9;c.drawRoundRect(-13,y-3,13,y+3,2,2,a);c.drawPoint(-8,y,a);}}
    if(i==2){c.rotate(35);c.drawRoundRect(-10,-10,10,15,3,3,a);c.drawRect(-6,-17,6,-10,a);c.drawLine(-4,9,4,9,a);c.drawPoint(0,-4,a);}
    c.restore();}
  }
 }
}
