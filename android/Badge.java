package lab.smsnas;
import android.content.*;
import org.json.*;
final class Badge {
 static LinkState state(SharedPreferences p,boolean lab,String ip){
  if(!lab)return LinkState.OFF;
  String did=p.getString("did",""),peer=p.getString("member","");
  if(did.isEmpty()||!p.contains("config"))return LinkState.LAB;
  try{
   JSONObject cfg=new JSONObject(p.getString("config","{}"));
   String group=cfg.getString("group_id");long version=cfg.getLong("group_version");
   if(!did.equals(cfg.getString("target_agent_id"))||version<=0)return LinkState.LAB;
   JSONArray dropped=new JSONObject(p.getString("retired","{}")).optJSONArray(group);
   JSONObject members=cfg.getJSONObject("members");
   boolean paired=members.length()==2&&!peer.isEmpty()&&!peer.equals(did)&&members.has(peer);
   boolean addr=ip.startsWith("10.60.")&&ip.equals(members.getJSONObject(did).getString("agent_ip"));
   return LinkState.classify(true,addr,group,p.getString("active",""),paired,dropped!=null&&dropped.getLong(0)>=version);
  }catch(Exception e){return LinkState.LAB;}
 }
 static LinkState read(Context c){
  try{Flow.lab(c,Flow.sub(c));}catch(Exception e){return LinkState.OFF;}
  String ip="";try{ip=Flow.localIP();}catch(Exception ignored){}
  return state(Flow.prefs(c),true,ip);
 }
 static int icon(LinkState l){
  if(l==LinkState.OFF)return android.R.drawable.stat_notify_sync_noanim;
  return l==LinkState.ACN?R.drawable.acn_link:R.drawable.lab_six;
 }
}
