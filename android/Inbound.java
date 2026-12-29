package lab.smsnas;
import android.content.*;
import android.provider.Telephony;
import android.telephony.SmsMessage;
public class Inbound extends BroadcastReceiver {
 public void onReceive(Context c,Intent a){
  if(a.getData()==null)return;
  try{if(a.getIntExtra("subscription",-1)!=Flow.sub(c))return;for(SmsMessage m:Telephony.Sms.Intents.getMessagesFromIntent(a)){
   if("89116001".equals(m.getOriginatingAddress()))Flow.accept(c,m.getUserData(),a.getData().getPort());
  }}catch(Exception x){Flow.log(c,"下行解析异常 · "+x.getMessage());}
 }
}
