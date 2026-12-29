package lab.smsnas;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.*;
import android.os.*;
import android.telephony.*;
import java.util.*;
public class PairingService extends Service implements SharedPreferences.OnSharedPreferenceChangeListener {
 static boolean auto(SharedPreferences p){return p.getBoolean("published",false)&&p.getBoolean("auto",true);}
 static boolean wanted(SharedPreferences p){return auto(p)||p.getBoolean("statusBadge",true);}
 static void update(Context c){
  Intent i=new Intent(c,PairingService.class);
  if(!wanted(Flow.prefs(c))){c.stopService(i);return;}
  if(c.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION")!=PackageManager.PERMISSION_GRANTED||
    c.checkSelfPermission("android.permission.READ_PHONE_STATE")!=PackageManager.PERMISSION_GRANTED)return;
  try{c.startForegroundService(i);}catch(RuntimeException e){Flow.log(c,"后台组网不可用 · "+e.getMessage());}
 }
 final Handler handler=new Handler(Looper.getMainLooper());
 final Runnable redraw=this::render;
 final Runnable settle=()->render();
 void changed(){
  handler.removeCallbacks(redraw);handler.postDelayed(redraw,150);
  handler.removeCallbacks(settle);handler.postDelayed(settle,1800);
 }
 final Set<String> relevant=new HashSet<>(Arrays.asList("statusBadge","published","auto","active","member","did","config","retired"));
 public void onSharedPreferenceChanged(SharedPreferences p,String key){
  if(key==null||relevant.contains(key))changed();
 }
 final ConnectivityManager.NetworkCallback network=new ConnectivityManager.NetworkCallback(){
  public void onAvailable(Network n){changed();}
  public void onLost(Network n){changed();}
  public void onLinkPropertiesChanged(Network n,LinkProperties p){changed();}
 };
 TelephonyManager phone; int subId=-1;
 final PhoneStateListener radio=new PhoneStateListener(){
  public void onServiceStateChanged(ServiceState s){changed();}
  public void onDataConnectionStateChanged(int s,int type){changed();}
 };
 final SubscriptionManager.OnSubscriptionsChangedListener sims=new SubscriptionManager.OnSubscriptionsChangedListener(){
  public void onSubscriptionsChanged(){bindPhone();changed();}
 };
 void bindPhone(){
  int next=-1;try{next=Flow.sub(this);}catch(Exception ignored){}
  if(next==subId)return;
  try{
   if(phone!=null)phone.listen(radio,PhoneStateListener.LISTEN_NONE);
   subId=-1;phone=null;
   if(next>=0){
    phone=getSystemService(TelephonyManager.class).createForSubscriptionId(next);
    phone.listen(radio,PhoneStateListener.LISTEN_SERVICE_STATE|PhoneStateListener.LISTEN_DATA_CONNECTION_STATE);subId=next;
   }
  }catch(RuntimeException e){android.util.Log.w("ACN.Badge","SIM 回调不可用",e);}
 }
 String last="";
 public void onCreate(){
  super.onCreate();
  Flow.prefs(this).registerOnSharedPreferenceChangeListener(this);
  try{getSystemService(SubscriptionManager.class).addOnSubscriptionsChangedListener(getMainExecutor(),sims);}catch(RuntimeException ignored){}
  bindPhone();
  try{getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR).build(),network,handler);}catch(RuntimeException ignored){}
 }
 void render(){
  SharedPreferences p=Flow.prefs(this);
  if(!wanted(p)){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return;}
  boolean show=p.getBoolean("statusBadge",true);
  LinkState state=show?Badge.read(this):LinkState.OFF;
  String title=show?state.title:"ACN · 自动接受已开启";
  String detail=state==LinkState.OFF?(show?"等待 SIM 2 注册 001/02":"点按管理组网邀请"):
   state==LinkState.ACN?"6G 实验网  ·  001/02  ·  双端组网已确认":
   state==LinkState.WAIT?"001/02  ·  等待组网和地址确认":
   state==LinkState.SOLO?"001/02  ·  等待对端加入":"001/02  ·  "+(auto(p)?"自动接受组网邀请":"点按进入 ACN 实验台");
  String tag=title+" "+detail;
  if(tag.equals(last))return;
  NotificationManager manager=getSystemService(NotificationManager.class);
  String key="acn_pair";
  manager.createNotificationChannel(new NotificationChannel(key,"实验网与 ACN 状态",NotificationManager.IMPORTANCE_LOW));
  PendingIntent action=PendingIntent.getActivity(this,0,new Intent(this,Home.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Notification.Builder builder=new Notification.Builder(this,key).setSmallIcon(Badge.icon(state)).setContentTitle(title)
   .setContentText(detail).setColor(0xff007565).setShowWhen(false).setOnlyAlertOnce(true)
   .setOngoing(true).setContentIntent(action).setCategory(Notification.CATEGORY_STATUS);
  if(Build.VERSION.SDK_INT>=31)builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
  startForeground(16002,builder.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
  last=tag;
  android.util.Log.i("ACN.Badge",tag);
 }
 public int onStartCommand(Intent i,int flags,int id){render();return START_STICKY;}
 public void onDestroy(){
  Flow.prefs(this).unregisterOnSharedPreferenceChangeListener(this);
  try{if(phone!=null)phone.listen(radio,PhoneStateListener.LISTEN_NONE);}catch(RuntimeException ignored){}
  try{getSystemService(SubscriptionManager.class).removeOnSubscriptionsChangedListener(sims);}catch(RuntimeException ignored){}
  try{getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);}catch(RuntimeException ignored){}
  handler.removeCallbacksAndMessages(null);super.onDestroy();
 }
 public IBinder onBind(Intent i){return null;}
}
