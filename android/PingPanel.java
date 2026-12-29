package lab.smsnas;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.content.*;
import android.app.*;
import java.util.*;
import java.io.*;
import java.util.regex.*;
import java.text.SimpleDateFormat;
class PingPanel {
 final Home h;
 int target=0,count=5,tries;
 volatile java.lang.Process proc;volatile boolean stopped;
 String dest="",source="",status="",transcript="";
 boolean running=false;
 ArrayList<Float> times=new ArrayList<>();
 PingPanel(Home home){h=home;}
 static boolean valid(String ip){
  String[] parts=ip.split("\\.",-1);
  if(parts.length!=4)return false;
  for(String x:parts)if(!x.matches("0|[1-9][0-9]{0,2}")||Integer.parseInt(x)>255)return false;
  return ip.startsWith("10.")||ip.startsWith("192.168.")||(ip.startsWith("172.")&&Integer.parseInt(parts[1])>=16&&Integer.parseInt(parts[1])<=31);
 }
 String address(){return target==0?h.peer():target==1?Lab.PING_IP:h.p.getString("customIP","");}
 void custom(){
  EditText e=new EditText(h);e.setHint("私网 IPv4 地址");e.setSingleLine();e.setText(h.p.getString("customIP",""));e.setInputType(0x2002);
  FrameLayout f=new FrameLayout(h);h.pad(f,20,8);f.addView(e);
  AlertDialog dialog=new AlertDialog.Builder(h).setTitle("自定义目标").setView(f).setPositiveButton("选用",null).setNegativeButton("取消",null).show();
  dialog.getButton(-1).setOnClickListener(v->{String s=e.getText().toString().trim();if(!valid(s)){e.setError("请输入有效的私网 IPv4 地址");return;}
   h.p.edit().putString("customIP",s).apply();target=2;dialog.dismiss();reset();});
 }
 void reset(){times.clear();tries=0;status="";transcript="";h.refresh(true);}
 void choices(LinearLayout card,String[] items,boolean host){
  LinearLayout a=h.row(false);card.addView(a,-1,-2);
  for(int i=0;i<items.length;i++){
   final int j=i;boolean on=host?target==i:count==(5<<i);
   TextView t=h.label(null,items[i],13,on?Home.WHITE:Home.MUTE,true);
   t.setGravity(Gravity.CENTER);t.setMinHeight(h.u(40));t.setBackground(h.bg(on?Home.TEAL:Home.BG,11));t.setEnabled(!running);
   t.setOnClickListener(v->{if(!host){count=5<<j;reset();}else if(j==2)custom();else{target=j;reset();}});
   if(i>0)h.space(a,6);h.weight(a,t);
  }
 }
 float avg(){float sum=0;for(float t:times)sum+=t;return times.isEmpty()?0:sum/times.size();}
 String ms(float t){return String.format(Locale.US,"%.1f",t);}
 String loss(){return tries<1?"—":Math.round(100f*(tries-times.size())/tries)+"%";}
 void draw(){
  LinearLayout b=h.block();h.heading(b,"测试目标","ICMP   /   IPv4");
  choices(b,new String[]{"组内对端","核心网","自定义"},true);h.space(b,8);
  h.detail(b,"源地址",h.ip);h.detail(b,"目标地址",address().isEmpty()?"待选择":address());
  h.space(b,9);choices(b,new String[]{"5 次","10 次","20 次"},false);h.space(b,10);
  boolean ok=h.online&&h.ip.startsWith("10.60.")&&valid(address());
  TextView button=h.label(b,running?"停止测试  ·  "+tries+" / "+count:ok?"开始 Ping":"等待蜂窝地址或测试目标",16,Home.INK,true);
  button.setGravity(Gravity.CENTER);button.setMinHeight(h.u(48));button.setBackground(h.bg(running?0xffffe8d5:Home.MINT,12));button.setEnabled(running||ok);button.setAlpha(ok||running?1:.5f);
  button.setOnClickListener(v->{if(running)stop();else start();});
  b=h.block();h.heading(b,"往返时延",running?"测试中":status.isEmpty()?"等待测试":status);
  LinearLayout a=h.row(false);b.addView(a,-1,-2);
  int i=0;for(String title:new String[]{"平均 / ms","丢包率","收到 / 发出"}){
   LinearLayout item=h.row(true);item.setGravity(Gravity.CENTER);h.weight(a,item);
   h.label(item,i==0?(times.isEmpty()?"—":ms(avg())):i==1?loss():times.size()+" / "+tries,21,Home.INK,true);h.label(item,title,12,Home.MUTE,false);i++;
  }
  h.space(b,10);b.addView(new Graph(),-1,h.u(98));h.space(b,8);
  h.text(b,times.isEmpty()?"使用 SIM 2 的实验网地址发送。":("最短 "+ms(Collections.min(times))+" ms      最长 "+ms(Collections.max(times))+" ms"));
  if(!transcript.isEmpty())h.link(b,"查看逐包记录",transcript);
  b=h.block();h.heading(b,"近期测试","本机 · 最近 8 次");String hist=h.val("pingHistory");
  if(hist.isEmpty())h.text(b,"完成测试后将在这里保留结果。");
  else for(String line:hist.split("\n")){String[] r=line.split("\\|");if(r.length==3){h.detail(b,r[0],r[1]);h.text(b,r[2]);h.space(b,6);}}
 }
 void stop(){stopped=true;java.lang.Process a=proc;if(a!=null)a.destroy();}
 void start(){
  if(running||!h.online||!valid(address()))return;
  source=h.ip;dest=address();running=true;stopped=false;reset();
  new Thread(()->{
   String problem="";int n=0;boolean any=false;
   try{
    if(!source.equals(Flow.localIP()))throw new IOException("本机地址已变更");
    Flow.check(h);java.lang.Process pr=new ProcessBuilder("/system/bin/ping","-n","-I",source,"-i","1","-c",""+count,"-W","2","-w",""+(count+3),dest).redirectErrorStream(true).start();
    proc=pr;if(stopped)pr.destroy();
    Pattern reply=Pattern.compile("icmp_seq=(\\d+).*time[=<]([0-9.]+)"),sent=Pattern.compile("(\\d+) packets transmitted");
    try(BufferedReader in=new BufferedReader(new InputStreamReader(pr.getInputStream()))){
     String line;
     while((line=in.readLine())!=null){
      String s=line;Matcher m=reply.matcher(s);Matcher tx=sent.matcher(s);
      if(tx.find())n=Integer.parseInt(tx.group(1));
      if(m.find()){
       int seq=Integer.parseInt(m.group(1));float t=Float.parseFloat(m.group(2));any=true;n=Math.max(n,seq);
       h.h.post(()->{if(seq>tries){tries=seq;times.add(t);}transcript+=s+"\n";if(h.tab==2)h.refresh(true);});
      }else h.h.post(()->transcript+=s+"\n");
     }
    }
    int rc=pr.waitFor();if(rc!=0&&!any&&n==0&&!stopped)problem="探测异常";
   }catch(Exception e){if(!stopped)problem="探测异常 · "+e.getMessage();}finally{if(proc!=null)proc.destroy();proc=null;}
   final int total=n;final String failure=problem;
   h.h.post(()->{
    tries=Math.max(tries,total);running=false;status=stopped?"已停止":!failure.isEmpty()?failure:times.isEmpty()?"无回复":"已完成";
    String history=new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date())+"|"+dest+"|"+status+"  ·  "+times.size()+" / "+tries+"  ·  "+(times.isEmpty()?"—":ms(avg())+" ms")+"  ·  丢包 "+loss()+"\n"+h.val("pingHistory");
    String[] lines=history.split("\n");h.p.edit().putString("pingHistory",String.join("\n",Arrays.copyOf(lines,Math.min(8,lines.length)))).apply();
    if(h.tab==2)h.refresh(true);
   });
  },"acn-ping").start();
 }
 class Graph extends View{
  Graph(){super(h);setBackground(h.bg(Home.BG,12));}
  protected void onDraw(Canvas canvas){
   Paint a=new Paint(1);a.setStrokeWidth(h.u(1));int w=getWidth(),ht=getHeight(),pad=h.u(12);
   a.setColor(0xffd7e2e7);for(int i=0;i<=2;i++)canvas.drawLine(pad,pad+i*(ht-2*pad)/2,w-pad,pad+i*(ht-2*pad)/2,a);
   if(times.isEmpty()){a.setColor(Home.MUTE);a.setTextSize(h.u(13));a.setTextAlign(Paint.Align.CENTER);canvas.drawText(running?"等待响应…":tries>0?"无响应":"暂无采样",w/2,ht/2+h.u(5),a);return;}
   float max=Math.max(1,Collections.max(times)),dx=(w-2f*pad)/count;
   for(int i=0;i<times.size();i++){
    float x=pad+dx*(i+.5f),y=ht-pad-(ht-2*pad)*times.get(i)/max;
    float r=Math.min(h.u(12),dx*.33f);a.setColor(i==times.size()-1?0xff00a180:0xff67ceb6);canvas.drawRoundRect(x-r,y,x+r,ht-pad,h.u(3),h.u(3),a);
   }
  }
 }
}
