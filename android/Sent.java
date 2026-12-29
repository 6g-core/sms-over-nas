package lab.smsnas;
import android.app.Activity;
import android.content.*;
import java.util.BitSet;
public class Sent extends BroadcastReceiver {
 public void onReceive(Context c,Intent a){
  int id=a.getIntExtra("id",0),index=a.getIntExtra("i",-1),n=a.getIntExtra("n",0);
  boolean ok=getResultCode()==Activity.RESULT_OK;
  if(a.getBooleanExtra("auto",false)){
   Messages.sent(c,id,ok?"已发送":"发送失败");
   Flow.log(c,ok?"自动应答已送达短信网关":"自动应答失败 · "+getResultCode());
   return;
  }
  SharedPreferences p=Flow.prefs(c);
  if(!Flow.busy(c)||id!=p.getInt("id",0)||n!=p.getInt("parts",0)||index<0||index>=n||index>=p.getInt("progress",0))return;
  BitSet bits=BitSet.valueOf(Flow.decode(p.getString("sentBits","")));
  if(bits.get(index))return;
  if(!ok){
   Messages.sent(c,id,"第 "+(index+1)+" 片失败");
   Flow.done(c,"短信第 "+(index+1)+" 片发送失败 · Android "+getResultCode());return;
  }
  bits.set(index);
  int count=bits.cardinality();
  p.edit().putInt("confirmed",count).putString("sentBits",Flow.encode(bits.toByteArray())).apply();
  if(count<n)Flow.pump(c);
  if(Flow.busy(c))Messages.sent(c,id,count==n?"已发送":count+"/"+n);
  Flow.log(c,"上行已确认 "+count+"/"+n+" · 片 "+(index+1));
 }
}
