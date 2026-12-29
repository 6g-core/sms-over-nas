package lab.smsnas;
import android.app.*;
import android.content.*;
import android.os.*;
import android.telephony.*;
import android.util.*;
import android.util.Base64;
import org.json.*;
import java.nio.*;
import java.io.*;
import java.security.SecureRandom;
import java.util.*;
import java.text.SimpleDateFormat;
final class Flow {
 static SharedPreferences prefs(Context c){return c.getSharedPreferences("acn",0);}
 static void log(Context c,String event){
  String s=new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date())+"   "+event;
  Log.i("ACN.C6",s);String hist=s+"\n"+prefs(c).getString("history","");
  prefs(c).edit().putString("history",hist.substring(0,Math.min(24000,hist.length()))).apply();
 }
 static int sub(Context c){
  SubscriptionInfo info=c.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoForSimSlotIndex(1);
  if(info==null)throw new IllegalStateException("请插入 00102 实验卡 · SIM 2");
  return info.getSubscriptionId();
 }
 static TelephonyManager check(Context c){
  int sid=sub(c);
  if(SubscriptionManager.getDefaultSmsSubscriptionId()!=sid)throw new IllegalStateException("请选择 SIM 2");
  return lab(c,sid);
 }
 static TelephonyManager lab(Context c,int sid){
  TelephonyManager t=c.getSystemService(TelephonyManager.class).createForSubscriptionId(sid);
  if(!"00102".equals(t.getSimOperator())||!"00102".equals(t.getNetworkOperator())||t.isNetworkRoaming()||t.getDataNetworkType()!=TelephonyManager.NETWORK_TYPE_NR)throw new IllegalStateException("需注册实验网 00102 · 5G SA");
  boolean home=false;
  ServiceState state=t.getServiceState();
  if(Build.VERSION.SDK_INT>=30 && state!=null){
   for(NetworkRegistrationInfo info:state.getNetworkRegistrationInfoList()){
    CellIdentity cell=info.getCellIdentity();
    if(info.isRegistered() && cell instanceof CellIdentityNr && ((CellIdentityNr)cell).getNci()==Lab.NCI)home=true;
   }
  }
  if(!home)throw new IllegalStateException("等待实验小区 · 请开启定位");
  return t;
 }
 static boolean busy(Context c){return prefs(c).getLong("until",0)>System.currentTimeMillis();}
 static byte[] decode(String s){return Base64.decode(s,Base64.NO_WRAP);}
 static String encode(byte[] s){return Base64.encodeToString(s,Base64.NO_WRAP);}
 static void done(Context c,String text){
  prefs(c).edit().remove("raw").remove("until").putString("last",text).apply();log(c,text);
 }
 static String localIP()throws Exception{
  for(java.net.NetworkInterface i:Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
   for(java.net.InetAddress a:Collections.list(i.getInetAddresses()))if(a.getHostAddress().startsWith("10.60."))return a.getHostAddress();
  throw new IOException("请先连接 internet 数据会话");
 }
 static String title(String op){
  switch(op){case "register":return "注册设备身份";case "deregister":return "设备身份去注册";case "ability":return "获取网络能力";case "publish":return "发布名片";case "discover":return "发现设备";case "group":return "建立私有组";case "dissolve":return "解散网络";case "sendIntent":return "申请策略";case "deleteIntent":return "撤销策略";case "probe":return "链路探测";}return op;
 }
 static int type(String op){
  switch(op){case "register":return 1;case "deregister":return 4;case "ability":return 20;case "publish":return 23;case "discover":return 9;case "group":return 13;}return 0;
 }
 static void start(Context c,String op){
  if(busy(c))return;
  if(op.equals("setup")){
   SharedPreferences p=prefs(c);
   op=!p.contains("did")?"register":!p.contains("vc1")?"ability":!p.getBoolean("published",false)?"publish":"discover";
   prefs(c).edit().putBoolean("chain",true).apply();
  }else prefs(c).edit().putBoolean("chain",false).apply();
  submit(c,op);
 }
 static void submit(Context c,String op){
  SharedPreferences p=prefs(c);
  try{
   check(c);SecureRandom rnd=new SecureRandom();int id=rnd.nextInt(),tx=rnd.nextInt(255)+1,t=type(op);
   String did=p.getString("did","");byte[] raw;
   if(t==0){
    JSONObject req=new JSONObject().put("uc","UC1").put("op",op).put("id",Integer.toHexString(id));
    if("dissolve".equals(op)){
     JSONObject cfg=new JSONObject(p.getString("config","{}"));String gid=cfg.getString("group_id");long ver=cfg.getLong("group_version");
     if(!gid.equals(p.getString("active","")))throw new IOException("仅创建方可解散");
     req.put("gid",gid).put("v",ver);
     p.edit().putString("ending",gid).putLong("endingVersion",ver).apply();
    }
    raw=Wire.str(req.toString());
   }
   else if(t==1)raw=Wire.identity(tx);
   else if(t==4){
    if(did.isEmpty())throw new IOException("本机尚未注册");
    raw=Wire.deregister(tx,did);
    p.edit().putString("removing",did).commit();
   }
   else{
    if(did.isEmpty())throw new IOException("需要先申请身份");
    JSONObject j=new JSONObject().put("agent_id",did);
    if(t==20)j.put("intent","Issue Network Ability Credential");
    if(t==23){
     if(!p.contains("vc1"))throw new IOException("请先获取 VC1");
     j.put("priority",1).put("service_endpoints","http://"+localIP()+":18791/A2A/message").put("vc_list",new JSONArray().put(new JSONObject(p.getString("vc1",""))));
    }
    if(t==9)j.put("task_description","Find agents for "+p.getString("search","patrol")).put("required_skills",new JSONArray().put(p.getString("search","patrol"))).put("discovery_scope","intra_plmn").put("max_results",10);
    if(t==13){
     localIP();String target=p.getString("selected","");if(target.isEmpty()||target.equals(did))throw new IOException("先从发现结果选择对端");
     String name="C6-"+Integer.toHexString(target.hashCode());
     j.put("target_agents",new JSONArray().put(target)).put("group_config",new JSONObject().put("group_name",name).put("scope","private").put("max_members",2).put("dnn","internet"));
    }
    raw=Wire.request(t,tx,j);
   }
   byte[] body=t==0?raw:Wire.pack(raw);int n=(body.length+124)/125;
   p.edit().putString("op",op).putInt("id",id).putInt("tx",tx).putInt("ver",Wire.format(raw,body))
     .putLong("started",System.currentTimeMillis()).putLong("until",System.currentTimeMillis()+135000)
     .putString("raw",encode(body)).putInt("progress",0).putInt("confirmed",0).remove("sentBits").putInt("parts",n).putString("last","等待回复").commit();
   Messages.record(c,true,id,t,raw,body,n);metric(c,true,raw.length,body.length,n,t);
   pump(c);
  }catch(Exception x){done(c,"未发送 · "+x.getMessage());}
 }
 static void metric(Context c,boolean ul,int len,int size,int count,int kind){
  SharedPreferences p=prefs(c);String key=ul?"up":"down";
  String line=(ul?"上行 ":"下行 ")+(kind==0?"UC1":String.format("N-%02X",kind))+" · "+len+(len==size?"":" → "+size)+" B · "+count+" 片";
  p.edit().putString(key,line).putInt("sms",p.getInt("sms",0)+count).putInt("saved",p.getInt("saved",0)+(len+124)/125-count).apply();log(c,line);
 }
 static void transmit(Context c,int id,int i,int n,int port,byte[] body,boolean auto)throws Exception{
  int sid=check(c).getSubscriptionId();
  Intent a=new Intent(c,Sent.class).setIdentifier(Integer.toHexString(id)+"."+i).putExtra("id",id).putExtra("i",i).putExtra("n",n).putExtra("auto",auto);
  PendingIntent pi=PendingIntent.getBroadcast(c,id+i,a,PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_IMMUTABLE);
  c.getSystemService(SmsManager.class).createForSubscriptionId(sid).sendDataMessage("89116001","89116000",(short)port,body,pi,null);
 }
 // Bound the number of submitted SMS. Android and the modem still own radio scheduling.
 static final int WINDOW=4;
 static void pump(Context c){
  SharedPreferences p=prefs(c);int id=p.getInt("id",0);
  try{
   if(!busy(c))return;
   byte[] b=decode(p.getString("raw",""));int n=p.getInt("parts",1);
   boolean acn=type(p.getString("op",""))!=0;
   int end=Math.min(n,p.getInt("confirmed",0)+WINDOW);
   for(int i=p.getInt("progress",0);i<end;i++){
    transmit(c,id,i,n,acn?16002:16001,acn?Wire.fragment(p.getInt("ver",2),id,b,i):b,false);
    p.edit().putInt("progress",i+1).apply();
   }
  }catch(Exception x){Messages.sent(c,id,"提交失败");done(c,"提交失败 · "+x.getMessage());}
 }
 static void respond(Context c,int t,int tx,String gid,boolean yes)throws Exception{
  byte[] b=Wire.frame(t,tx,Wire.join(new byte[]{(byte)(yes?0:1)},Wire.lp(Wire.str(gid))));
  if(b.length>125)throw new IOException("组 ID 过长");
  int id=new SecureRandom().nextInt();
  transmit(c,id,0,1,16002,Wire.fragment(3,id,b,0),true);
  Messages.record(c,true,id,t,b,b,1);metric(c,true,b.length,b.length,1,t);
 }
 static void retire(Context c,String gid,long version)throws Exception{
  SharedPreferences p=prefs(c);JSONObject old=new JSONObject(p.getString("config","{}"));
  JSONObject retired=new JSONObject(p.getString("retired","{}"));long now=System.currentTimeMillis();
  Iterator<String> it=retired.keys();while(it.hasNext())if(retired.getJSONArray(it.next()).getLong(1)<now-660000)it.remove();
  JSONArray prev=retired.optJSONArray(gid);
  retired.put(gid,new JSONArray().put(Math.max(version,prev==null?0:prev.getLong(0))).put(now));
  SharedPreferences.Editor e=p.edit().putString("retired",retired.toString());
  if(gid.equals(old.optString("group_id"))&&version==old.optLong("group_version")){
   e.remove("config").remove("configTime").remove("member").remove("selected");
   if(gid.equals(p.getString("active","")))e.remove("active");
   e.putString("last","已收到 ACF 撤销通知");
  }
  e.commit();
 }
 static void accept(Context c,byte[] data,int port)throws Exception{
  SharedPreferences p=prefs(c);int id=p.getInt("id",0);
  if(port==16001){
   JSONObject j=new JSONObject(Wire.text(data));
   if(!busy(c)||!Integer.toHexString(id).equals(j.optString("id"))||!p.getString("op","").equals(j.optString("op")))return;
   Messages.record(c,false,id,0,data,data,1);metric(c,false,data.length,data.length,1,0);
   if("dissolve".equals(j.optString("op"))){
    String gid=j.getString("gid"),act=j.getString("act");long v=j.getLong("v");
    if(!gid.equals(p.getString("ending",""))||v!=p.getLong("endingVersion",0))return;
    if("DISSOLVED".equals(act)){retire(c,gid,v);done(c,"已解散网络 · 核心网确认组已移除");}
    else if("NOT_FOUND".equals(act)){retire(c,gid,v);done(c,"核心网已无此组 · 已移除本机旧配置");}
    else done(c,"解散未确认 · "+("NOT_OWNER".equals(act)?"仅创建者可解散":"STALE".equals(act)?"组版本已变化，请重新确认组网":"BUSY".equals(act)?"核心网忙，请稍后重试":act));
    return;
   }
   p.edit().putString("policy",j.toString()).apply();
   done(c,"策略回复 · "+j.getString("act")+" · "+(System.currentTimeMillis()-p.getLong("started",0))+" ms");return;
  }
  if(port!=16002||data.length<9||data.length>133||data[0]!=65)return;
  ByteBuffer buf=ByteBuffer.wrap(data);buf.get();int ver=buf.get()&255,mid=buf.getInt(),i=buf.get()&255,n=buf.get()&255;
  if((ver!=1&&ver!=2&&ver!=3&&ver!=130&&ver!=131)||i>=n||i<n-1&&data.length!=133)return;
  String key="rx."+Integer.toHexString(mid)+".";
  SharedPreferences.Editor ed=p.edit();long now=System.currentTimeMillis();
  for(String k:p.getAll().keySet())if(k.startsWith("rx.")&&now-p.getLong(k.substring(0,k.lastIndexOf('.')+1)+"at",0)>180000)ed.remove(k);
  if(p.getInt(key+"fmt",n*256+ver)!=n*256+ver)throw new IOException("分片版本冲突");
  String val=encode(Arrays.copyOfRange(data,8,data.length));
  if(!p.getString(key+i,val).equals(val))throw new IOException("分片冲突");
  ed.putLong(key+"at",now).putInt(key+"fmt",n*256+ver).putString(key+i,val).commit();
  log(c,"下行分片 "+(i+1)+"/"+n);
  ByteArrayOutputStream all=new ByteArrayOutputStream();
  for(int j=0;j<n;j++){String x=p.getString(key+j,null);if(x==null)return;all.write(decode(x));}
  ed=p.edit();for(String k:p.getAll().keySet())if(k.startsWith(key))ed.remove(k);ed.apply();
  byte[] raw=Wire.unpack(ver,all.toByteArray());ByteBuffer b=ByteBuffer.wrap(raw);
  if(raw.length<9||b.getInt()!=0x7e00680e||(b.getShort()&65535)!=b.remaining()||b.get()!=1)throw new IOException("ACN 信封异常");
  int t=b.get()&255,tx=b.get()&255;
  Messages.record(c,false,mid,t,raw,all.toByteArray(),n);metric(c,false,raw.length,all.size(),n,t);
  String did=p.getString("did","");
  if(t==16||t==18){
   check(c);JSONObject obj=new JSONObject(field(b));if(b.hasRemaining())throw new IOException("多余字段");
   if(t==16){
    JSONObject g=obj.getJSONObject("group_info");
    String from=obj.getJSONObject("group_administrator").getString("agent_id");
    if(!did.equals(g.getString("target_agent_id"))||from.isEmpty()||from.equals(did)||!p.getBoolean("published",false))return;
    boolean enabled=p.getBoolean("auto",true)&&!(busy(c)&&"deregister".equals(p.getString("op","")));
    respond(c,17,tx,g.getString("group_id"),enabled);
    p.edit().putString("invitation",obj.toString()).apply();log(c,enabled?"已接受组网邀请":"已拒绝组网邀请");return;
   }
   if("acf_group_invalidated".equals(obj.optString("notification_type"))){
    Wire.verify(obj,did,"");String removed=obj.getString("group_id");
    retire(c,removed,obj.getLong("group_version"));
    respond(c,19,tx,removed,true);log(c,"ACF 撤销通知验签通过 · "+removed);return;
   }
   String other="";Iterator<String> ids=obj.getJSONObject("members").keys();while(ids.hasNext()){String a=ids.next();if(!a.equals(did))other=a;}
   Wire.verify(obj,did,other);
   String gid=obj.getString("group_id");
   JSONArray revoked=new JSONObject(p.getString("retired","{}")).optJSONArray(gid);
   if(revoked!=null&&revoked.getLong(0)>=obj.getLong("group_version"))throw new IOException("配置已撤销");
   JSONObject old=new JSONObject(p.getString("config","{}"));
   if(gid.equals(old.optString("group_id"))&&obj.getLong("group_version")<old.optLong("group_version"))throw new IOException("过期配置");
   if(other.isEmpty()){
    if(gid.equals(old.optString("group_id"))){
     p.edit().remove("member").remove("selected").remove("discovery").putString("active",gid)
       .putString("config",obj.toString()).putLong("configTime",now).putString("last","对端已退出 · 组内仅剩本机").commit();
    }
    respond(c,19,tx,gid,true);log(c,"已确认单成员组配置 · "+gid);return;
   }
   p.edit().putString("member",other).putString("config",obj.toString()).putLong("configTime",now).commit();
   respond(c,19,tx,gid,true);log(c,"ACF 验签通过 · 已确认组配置");return;
  }
  if(!busy(c)||id!=mid||tx!=p.getInt("tx",0))return;
  String op=p.getString("op","");int expected=type(op)+1;
  if(expected==5&&t==12){
   int cause=b.get()&255,which=b.get()&255;
   String[] why={"未知原因","身份不存在","签名无效","请求校验失败","无操作权限","核心网内部错误"};
   done(c,"去注册被拒绝 · "+(cause<why.length?why[cause]:"原因 "+cause)+" · 字段 "+which);return;
  }
  if(t==15&&expected==14){
   int cause=b.get()&255;
   String[] why={"未知原因","本机身份无效","对端身份无效，请重新发现","对端拒绝了邀请","对端应答超时，请检查对端连接后重试","请求校验失败","签名无效","核心网内部错误"};
   done(c,"组网失败 · "+(cause<why.length?why[cause]:"原因 "+cause)+" · N-0F");return;
  }
  if(t!=expected){done(c,String.format("N-%02X 拒绝 · 原因 %d · 字段 %d",t,b.hasRemaining()?b.get()&255:0,b.hasRemaining()?b.get()&255:0));return;}
  String msg="";
  if(t==2){
   String aid=field(b),vc=field(b);new JSONObject(vc);
   if(b.hasRemaining())throw new IOException("VC0 长度");
   ed=p.edit();if(!aid.equals(did))ed.remove("vc1").remove("published").remove("config").remove("active").remove("selected").remove("member").remove("discovery");
   ed.putString("did",aid).putString("vc",encode(Wire.str(vc))).apply();
  }else if(t==5){
   if(b.hasRemaining()||did.isEmpty()||!did.equals(p.getString("removing","")))throw new IOException("去注册应答与设备不匹配");
   ed=p.edit();
   for(String fieldName:new String[]{"did","vc","vc1","published","invitation","selected","discovery","discovered","skill","member","config","configTime","active","ending","endingVersion","removing","policy","chain"})ed.remove(fieldName);
   ed.commit();PairingService.update(c);msg=" · 已撤销身份与名片";
  }else if(t==21){
   JSONObject vc=new JSONObject(field(b)).getJSONObject("vc1");p.edit().putString("vc1",vc.toString()).apply();
  }else if(t==24){p.edit().putBoolean("published",true).apply();PairingService.update(c);}
  else if(t==10){JSONObject obj=new JSONObject(field(b));SharedPreferences.Editor disc=p.edit().putString("discovery",obj.toString()).putString("skill",p.getString("search","patrol")).putLong("discovered",System.currentTimeMillis()).remove("selected");
   disc.apply();msg=" · "+obj.getJSONArray("result").length()+" 个匹配";}
  else if(t==14){String gid=field(b);p.edit().putString("active",gid).apply();msg=" · 核心网已确认";}
  long elapsed=System.currentTimeMillis()-p.getLong("started",System.currentTimeMillis());
  done(c,title(op)+"成功"+msg+String.format(Locale.US," · %.2f 秒",elapsed/1000.0));
  if(p.getBoolean("chain",false)&&(t==2||t==21||t==24))start(c,"setup");
 }
 static String field(ByteBuffer b)throws Exception{
  int n=b.getShort()&65535;if(n>b.remaining())throw new IOException("字段长度");byte[] x=new byte[n];b.get(x);return Wire.text(x);
 }
}
