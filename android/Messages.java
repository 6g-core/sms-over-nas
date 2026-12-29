package lab.smsnas;
import android.app.*;
import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.nio.*;
import java.util.*;
import java.text.SimpleDateFormat;
class Messages extends SQLiteOpenHelper {
 static Messages db;
 static synchronized Messages get(Context c){if(db==null)db=new Messages(c.getApplicationContext());return db;}
 Messages(Context c){super(c,"acn-track.db",null,1);}
 public void onCreate(SQLiteDatabase d){d.execSQL("CREATE TABLE nas(seq INTEGER PRIMARY KEY AUTOINCREMENT,at INTEGER,ul INTEGER,mid INTEGER,tx INTEGER,kind INTEGER,raw BLOB,wire BLOB,parts INTEGER,status TEXT)");}
 public void onUpgrade(SQLiteDatabase d,int a,int b){}
 static void record(Context c,boolean ul,int mid,int kind,byte[] raw,byte[] wire,int n){
  ContentValues v=new ContentValues();v.put("at",System.currentTimeMillis());v.put("ul",ul?1:0);v.put("mid",mid);v.put("tx",kind==0?0:raw[8]&255);v.put("kind",kind);v.put("raw",raw);v.put("wire",wire);v.put("parts",n);v.put("status",ul?"提交中":"已接收");
  try{get(c).getWritableDatabase().insertOrThrow("nas",null,v);}catch(SQLException e){Flow.log(c,"记录写入失败");}
 }
 static void sent(Context c,int mid,String status){
  try{get(c).getWritableDatabase().execSQL("UPDATE nas SET status=? WHERE seq=(SELECT max(seq) FROM nas WHERE ul=1 AND mid=?)",new Object[]{status,mid});}catch(SQLException ignored){}
 }
 static String name(int k){
  switch(k){case 0:return "UC1 操作";case 1:return "注册设备身份";case 4:return "身份去注册";case 5:return "去注册确认";case 12:return "去注册拒绝";case 2:return "身份凭证";case 3:return "身份拒绝";case 6:return "更新名片";case 7:return "更新确认";case 9:return "发现请求";case 10:return "发现结果";case 11:return "发现拒绝";case 13:return "创建组";case 14:return "组网接受";case 15:return "组网拒绝";case 16:return "入组邀请";case 17:return "邀请应答";case 18:return "组配置与撤销";case 19:return "配置应答";case 20:return "申请网络能力";case 21:return "能力凭证";case 22:return "能力拒绝";case 23:return "发布名片";case 24:return "发布确认";case 25:return "发布拒绝";default:return "ACN 消息";}
 }
 static String code(int k){return k==0?"UC1":String.format(Locale.ROOT,"N-%02X",k);}
 static String time(long stamp,boolean full){return new SimpleDateFormat(full?"yyyy-MM-dd HH:mm:ss.SSS":"HH:mm:ss",Locale.ROOT).format(new Date(stamp));}
 static String hex(byte[] data){
  StringBuilder s=new StringBuilder();String digits="0123456789ABCDEF";for(int j=0;j<data.length;j++){
   int a=data[j]&255;s.append(digits.charAt(a>>4)).append(digits.charAt(a&15));s.append((j+1)%12==0?'\n':' ');
  }return s.toString();
 }
 static byte[] bin(ByteBuffer b){int len=b.getShort()&65535;if(len>b.remaining())throw new IllegalArgumentException();byte[] v=new byte[len];b.get(v);return v;}
 static String fields(int k,byte[] raw)throws Exception{
  if(k==0)return new JSONObject(Wire.text(raw)).toString(2);
  ByteBuffer b=ByteBuffer.wrap(raw);b.position(9);StringBuilder s=new StringBuilder();
  switch(k){
   case 1:s.append("所有者  "+Flow.field(b)+"\n名称  "+Flow.field(b)+"\n公钥  "+Flow.encode(bin(b))+"\n描述  "+Flow.field(b)+"\n时间  "+time(b.getLong(),true)+"\n签名  "+Flow.encode(bin(b))+"\n元数据  "+Flow.field(b));break;
   case 2:s.append("DID  "+Flow.field(b)+"\nVC0\n"+new JSONObject(Flow.field(b)).toString(2));break;
   case 4:s.append("DID  "+Flow.field(b)+"\n原因  "+(b.get()&255)+" · 用户主动去注册\n时间  "+time(b.getLong(),true)+"\n签名证明\n"+new JSONObject(Flow.field(b)).toString(2));break;
   case 5:s.append("IDM 已接受设备身份去注册，事务号与上行 N-04 对应。");break;
   case 14:s.append("组 ID  "+Flow.field(b));break;
   case 17:case 19:s.append((b.get()==0?(k==17?"接受邀请":"确认配置"):"拒绝")+"\n组 ID  "+Flow.field(b));break;
   case 3:case 12:case 11:case 15:case 22:case 25:s.append("原因  "+(b.get()&255));if(b.hasRemaining())s.append("\n字段  "+(b.get()&255));break;
   case 24:s.append("核心网已接受该事务的名片。");break;
   default:if(b.remaining()>1)s.append(new JSONObject(Flow.field(b)).toString(2));break;
  }
  if(b.remaining()>0){byte[] rest=new byte[b.remaining()];b.get(rest);s.append("\n剩余字段\n"+hex(rest));}return s.toString();
 }
 int filter=0,offset=0;
 void render(Home h,LinearLayout block){
  LinearLayout filters=h.row(false);block.addView(filters,-1,-2);
  for(int i=0;i<3;i++){int n=i;TextView v=h.label(null,new String[]{"全部","上行","下行"}[i],14,i==filter?Home.WHITE:Home.MUTE,true);
   v.setBackground(h.bg(i==filter?Home.TEAL:Home.BG,12));v.setGravity(Gravity.CENTER);v.setMinHeight(h.u(38));if(i>0)h.space(filters,6);
   v.setOnClickListener(view->{filter=n;offset=0;h.refresh(true);});h.weight(filters,v);}
  String cond=filter==0?"":" WHERE ul="+(filter==1?1:0);
  try(Cursor cur=getReadableDatabase().rawQuery("SELECT seq,at,ul,kind,tx,length(raw),length(wire),parts,status FROM nas"+cond+" ORDER BY seq DESC LIMIT 21 OFFSET "+offset,null)){
   if(!cur.moveToFirst()){h.space(block,14);h.text(block,"尚无消息。启用记录后，完整消息会保存在本机。");}
   else do{
    if(cur.getPosition()>=20)break;
    long seq=cur.getLong(0);boolean ul=cur.getInt(2)!=0;int k=cur.getInt(3);
    h.space(block,13);LinearLayout entry=h.row(true);block.addView(entry,-1,-2);
    LinearLayout line=h.row(false);entry.addView(line,-1,-2);h.pill(line,ul?"↑ 上行":"↓ 下行",ul?Home.TEAL:0xff345da9,ul?Home.PALE:0xffe7efff);
    h.space(line,8);h.weight(line,h.label(null,(k==0?"":code(k)+"  ")+name(k),14,Home.INK,true));h.label(line,time(cur.getLong(1),false),12,Home.MUTE,false);
    h.space(entry,5);int len=cur.getInt(5),size=cur.getInt(6);
    h.label(entry,(k==0?"":"TX "+cur.getInt(4)+"   ·   ")+len+(len!=size?" → "+size:"")+" B   ·   "+cur.getInt(7)+" 片   ·   "+cur.getString(8)+"   ›",12,Home.MUTE,false);
    entry.setOnClickListener(v->show(h,seq));h.space(entry,13);View divider=new View(h);divider.setBackgroundColor(Home.BG);entry.addView(divider,-1,h.u(1));
   }while(cur.moveToNext());
   if(offset>0||cur.getCount()>20){h.space(block,9);LinearLayout a=h.row(false);block.addView(a,-1,-2);
    if(offset>0)h.pill(a,"上一页",Home.TEAL,Home.PALE).setOnClickListener(v->{offset-=20;h.go(4);});
    h.space(a,15);if(cur.getCount()>20)h.pill(a,"下一页",Home.TEAL,Home.PALE).setOnClickListener(v->{offset+=20;h.go(4);});}
  }
 }
 void show(Home h,long seq){
  try(Cursor c=getReadableDatabase().rawQuery("SELECT at,ul,kind,tx,mid,raw,wire,parts,status FROM nas WHERE seq=?",new String[]{""+seq})){
   if(!c.moveToFirst())return;
   boolean ul=c.getInt(1)!=0;int k=c.getInt(2);byte[] raw=c.getBlob(5),w=c.getBlob(6);
   ScrollView scroll=new ScrollView(h);LinearLayout col=h.row(true);h.pad(col,20,14);scroll.addView(col);
   h.text(col,time(c.getLong(0),true));h.detail(col,"事务号",k==0?"—":""+c.getInt(3));h.detail(col,"消息 ID",String.format("%08X",c.getInt(4)));
   h.detail(col,"状态",c.getString(8));h.detail(col,"载荷",raw.length+" → "+w.length+" B · "+c.getInt(7)+" 片");h.detail(col,"压缩",raw.length==w.length?"无":"zlib");
   if(k!=0)h.detail(col,"NAS 头",hex(Arrays.copyOf(raw,9)).trim());
   String s;try{s=fields(k,raw);}catch(Exception ex){s="无法解析该字段，见下方原始字节。";}
   h.space(col,10);h.heading(col,"内容解析",name(k));h.text(col,s);h.space(col,14);h.heading(col,k==0?"UC1 原文":"ACN NAS 原文","HEX");
   TextView data=h.label(col,hex(raw),12,Home.INK,false);data.setTypeface(Typeface.MONOSPACE);data.setTextIsSelectable(true);
   if(w.length!=raw.length)h.link(col,"查看压缩后的字节",hex(w));
   new AlertDialog.Builder(h).setTitle((ul?"上行  ":"下行  ")+code(k)).setView(scroll).setPositiveButton("关闭",null).show();
  }
 }
}
