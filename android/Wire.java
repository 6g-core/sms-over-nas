package lab.smsnas;
import android.security.keystore.*;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.math.BigInteger;
import java.util.*;
import java.util.zip.*;
import java.time.*;
import java.time.format.*;
import org.json.*;
import android.util.Base64;
import java.security.spec.ECGenParameterSpec;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.io.*;
import java.nio.charset.StandardCharsets;
final class Wire {
 static byte[] str(String s){return s.getBytes(StandardCharsets.UTF_8);}
 static void put(DataOutputStream b,byte[] v)throws IOException{b.writeShort(v.length);b.write(v);}
 static byte[] identity(int tx)throws Exception{
  KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);
  String alias="acn.lab.c6.v1";
  if(!k.containsAlias(alias)){
   KeyPairGenerator g=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
   g.initialize(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build());
   g.generateKeyPair();
  }
  ByteArrayOutputStream buf=new ByteArrayOutputStream();
  DataOutputStream d=new DataOutputStream(buf);
  put(d,str("lab"));put(d,str("c6-agent"));put(d,k.getCertificate(alias).getPublicKey().getEncoded());put(d,str("Android"));d.writeLong(System.currentTimeMillis());
  byte[] prefix=buf.toByteArray();
  byte[] meta=str("{\"region\":\"lab\",\"os\":\"Android\",\"version\":\"1\"}");
  put(d,meta);
  Signature signer=Signature.getInstance("SHA256withECDSA");
  signer.initSign((PrivateKey)k.getKey(alias,null));signer.update(str("ACN-H-ID-v1\0"));signer.update(buf.toByteArray());
  byte[] sig=signer.sign();
  buf.reset();d.write(prefix);put(d,sig);put(d,meta);
  return ByteBuffer.allocate(9+buf.size()).putInt(0x7e00670e).putShort((short)(3+buf.size())).put((byte)1).put((byte)1).put((byte)tx).put(buf.toByteArray()).array();
 }
 static final String CORE=Lab.CORE;
 static final int MAX=125*255;
 static final String HEADER=b64(str("{\"alg\":\"ES256\",\"b64\":false,\"crit\":[\"b64\"]}"));
 static String b64(byte[] b){return Base64.encodeToString(b,11);}
 static String text(byte[] b){return new String(b,StandardCharsets.UTF_8);}
 static String canonical(Object o)throws Exception{
  if(o instanceof JSONObject){
   JSONObject obj=(JSONObject)o;TreeSet<String> keys=new TreeSet<>();obj.keys().forEachRemaining(keys::add);
   List<String> list=new ArrayList<>();for(String k:keys)list.add(canonical(k)+":"+canonical(obj.get(k)));return "{"+String.join(",",list)+"}";
  }
  if(o instanceof JSONArray){JSONArray a=(JSONArray)o;List<String> l=new ArrayList<>();for(int j=0;j<a.length();j++)l.add(canonical(a.get(j)));return "["+String.join(",",l)+"]";}
  if(o instanceof String)return JSONObject.quote((String)o).replace("\\/","/");
  return String.valueOf(o);
 }
 static byte[] join(byte[]... chunks)throws Exception{ByteArrayOutputStream b=new ByteArrayOutputStream();for(byte[] c:chunks)b.write(c);return b.toByteArray();}
 static byte[] hash(Object o)throws Exception{return MessageDigest.getInstance("SHA-256").digest(str(canonical(o)));}
 static String method(ECPublicKey k){
  byte[] raw=new byte[35],x=k.getW().getAffineX().toByteArray();raw[0]=(byte)128;raw[1]=36;raw[2]=(byte)(k.getW().getAffineY().testBit(0)?3:2);
  int n=Math.min(x.length,32);System.arraycopy(x,x.length-n,raw,35-n,n);
  String z="";BigInteger a=new BigInteger(1,raw);
  while(a.signum()>0){BigInteger[] qr=a.divideAndRemainder(BigInteger.valueOf(58));a=qr[0];z="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz".charAt(qr[1].intValue())+z;}
  return "did:key:z"+z+"#z"+z;
 }
 static byte[] unsigned(byte[] der)throws Exception{
  ByteBuffer b=ByteBuffer.wrap(der);b.position(2);byte[] out=new byte[64];
  for(int i=1;i<=2;i++){if(b.get()!=2)throw new IOException("DER");int n=b.get()&255;if(n>33)throw new IOException("ECDSA");byte[] x=new byte[n];b.get(x);n=Math.min(n,32);System.arraycopy(x,x.length-n,out,i*32-n,n);}
  return out;
 }
 static byte[] integer(byte[] a,int i)throws Exception{
  byte[] x=new BigInteger(1,Arrays.copyOfRange(a,i,i+32)).toByteArray();
  return join(new byte[]{2,(byte)x.length},x);
 }
 static void sign(JSONObject data)throws Exception{
  KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);String alias="acn.lab.c6.v1";
  String now=new DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(Instant.now());
  data.put("timestamp",now);
  JSONObject p=new JSONObject().put("type","JsonWebSignature2020").put("proof_purpose","authentication").put("created",now)
   .put("verification_method",method((ECPublicKey)k.getCertificate(alias).getPublicKey()));
  Signature s=Signature.getInstance("SHA256withECDSA");s.initSign((PrivateKey)k.getKey(alias,null));
  s.update(join(str(HEADER+"."),hash(p),hash(data)));
  p.put("jws",HEADER+".."+b64(unsigned(s.sign())));data.put("proof",p);
 }
 static void verify(JSONObject cfg,String did,String other)throws Exception{
  JSONObject data=new JSONObject(cfg.toString());JSONObject p=(JSONObject)data.remove("proof");
  String jws=(String)p.remove("jws");
  if(!jws.startsWith(HEADER+"..")||!"assertionMethod".equals(p.getString("proof_purpose"))||
    !"JsonWebSignature2020".equals(p.getString("type"))||!("acf_group_config".equals(data.getString("notification_type"))||"acf_group_invalidated".equals(data.getString("notification_type")))||
    Math.abs(System.currentTimeMillis()-Instant.parse(data.getString("timestamp")).toEpochMilli())>300000)throw new IOException("配置类型或时间异常");
  byte[] sig=Base64.decode(jws.substring(HEADER.length()+2),11);
  if(sig.length!=64)throw new IOException("签名长度");
  byte[] seq=join(integer(sig,0),integer(sig,32));
  Signature v=Signature.getInstance("SHA256withECDSA");
  v.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.decode(CORE,0))));
  v.update(join(str(HEADER+"."),hash(p),hash(data)));
  if(!v.verify(join(new byte[]{48,(byte)seq.length},seq)))throw new IOException("ACF 验签失败");
  if(did.isEmpty()||!did.equals(data.getString("target_agent_id"))||data.getString("group_id").isEmpty()||data.getLong("group_version")<=0)throw new IOException("组绑定异常");
  if("acf_group_invalidated".equals(data.getString("notification_type")))return;
  JSONObject m=data.getJSONObject("members");
  if(!did.equals(data.getString("target_agent_id"))||(m.length()!=2&&m.length()!=1))throw new IOException("组成员不匹配");
  for(String id:(m.length()==1?new String[]{did}:new String[]{did,other})){
   JSONObject o=m.getJSONObject(id);
   if(!id.equals(o.getString("agent_id"))||!o.getString("supi").startsWith("imsi-00102")||!o.getString("agent_ip").startsWith("10.60."))throw new IOException("成员绑定异常");
  }
 }
 static byte[] lp(byte[] b)throws Exception{return join(ByteBuffer.allocate(2).putShort((short)b.length).array(),b);}
 static byte[] frame(int kind,int tx,byte[] b)throws Exception{
  return join(new byte[]{126,0,103,14},lp(join(new byte[]{1,(byte)kind,(byte)tx},b)));
 }
 static byte[] deregister(int tx,String did)throws Exception{
  JSONObject data=new JSONObject().put("agent_id",did).put("reason","user_request");
  sign(data);
  long ms=Instant.parse(data.getString("timestamp")).toEpochMilli();
  byte[] fields=ByteBuffer.allocate(9).put((byte)3).putLong(ms).array();
  return frame(4,tx,join(lp(str(did)),fields,lp(str(canonical(data.getJSONObject("proof"))))));
 }
 static byte[] request(int kind,int tx,JSONObject obj)throws Exception{
  sign(obj);return frame(kind,tx,lp(str(canonical(obj))));
 }
 // Frozen templates shared with the bridge in sms_v3.dict. No subscriber keys or live profiles.
 static final byte[] SMS_DICT=str("{\"agent_id\":\"did:udid:agent.@6gc.local\",\"reason\":\"user_request\",\"timestamp\":\"2026-01-01T00:00:00.000Z\"}\n{\"agent_id\":\"did:udid:agent.@6gc.local\",\"discovery_scope\":\"intra_plmn\",\"max_results\":10,\"proof\":\n,\"required_skills\":[\"patrol\"],\"task_description\":\"Find agents for patrol\",\"timestamp\":\"2026-\n{\"agent_id\":\"did:udid:agent.@6gc.local\",\"group_config\":{\"dnn\":\"internet\",\"group_name\":\"C6-\",\"max_members\":2,\"scope\":\"private\"},\"proof\":\n,\"target_agents\":[\"did:udid:agent.@6gc.local\"],\"timestamp\":\"2026-\n{\"agent_id\":\"did:udid:agent.@6gc.local\",\"intent\":\"Issue Network Ability Credential\",\"proof\":\n{\"agent_id\":\"did:udid:agent.@6gc.local\",\"priority\":1,\"proof\":\n,\"service_endpoints\":\"http://10.60.0.:18791/A2A/message\",\"timestamp\":\"2026-\n,\"vc_list\":[{\"claims\":{\"network_abilities\":[\"agent_discovery\"]},\"credential_subject\":\"did:udid:agent.@6gc.local\",\"expiration_date\":\"2026-\",\"id\":\"urn:uuid:\",\"issuance_date\":\"2026-\",\"issuer\":\"did:udid:core@6gc.local\",\"proof\":\n{\"vc1\":{\"claims\":{\"agent_id\":\"did:udid:agent.@6gc.local\",\"agent_name\":\"c6-agent\",\"network_abilities\":[\"agent_discovery\"]},\"credentialSubject\":{\"id\":\"did:udid:agent.@6gc.local\"},\"type\":[\"VerifiableCredential\",\"BindingSIMCredential\"]}}\n{\"result\":[{\"agent_card\":{\"agent_id\":\"did:udid:agent.@6gc.local\",\"agent_name\":\"\",\"priority\":1,\"service_endpoints\":\"http://127.0.0.1:18791/A2A/message\",\"skills\":[\"patrol\"]},\"score\":1}]}\n{\"group_administrator\":{\"agent_id\":\"did:udid:agent.@6gc.local\"},\"group_info\":{\"group_id\":\"group-\",\"group_name\":\"C6-\",\"target_agent_id\":\"did:udid:agent.@6gc.local\"}}\n{\"group_id\":\"group-\",\"group_version\":1,\"members\":{\"did:udid:agent.@6gc.local\":{\"agent_id\":\"did:udid:agent.@6gc.local\",\"agent_name\":\"c6-agent\",\"supi\":\"imsi-\",\"service_endpoints\":\"http://10.60.0.:18791/A2A/message\",\"agent_ip\":\"10.60.0.\",\"skills\":[]},\n\":18791/A2A/message\",\"agent_ip\":\"10.60.0.\",\"skills\":[\"patrol\"]}},\"notification_type\":\"acf_group_config\",\"proof\":\n{\"group_id\":\"group-\",\"group_version\":1,\"notification_type\":\"acf_group_invalidated\",\"proof\":\n,\"reason\":\"owner_dissolved\",\"target_agent_id\":\"did:udid:agent.@6gc.local\",\"timestamp\":\"2026-01-01T00:00:00.000Z\",\"version\":\"1.0.0\"}\n{\"created\":\"2026-01-01T00:00:00.000Z\",\"jws\":\"eyJhbGciOiJFUzI1NiIsImI2NCI6ZmFsc2UsImNyaXQiOlsiYjY0Il19..\",\"proof_purpose\":\"assertionMethod\",\"type\":\"JsonWebSignature2020\",\"verification_method\":\"did:udid:core@6gc.local#keys-1\"}\n\",\"proof_purpose\":\"authentication\",\"type\":\"JsonWebSignature2020\",\"verification_method\":\"did:key:zDna#zDna\"}");
 static byte[] compress(byte[] raw,boolean dict){
  Deflater d=new Deflater(9);
  try{
   if(dict)d.setDictionary(SMS_DICT);
   d.setInput(raw);d.finish();byte[] buf=new byte[raw.length];int n=d.deflate(buf);
   if(d.finished()&&(n+124)/125<(raw.length+124)/125)return Arrays.copyOf(buf,n);
   return raw;
  }finally{d.end();}
 }
 static byte[] pack(byte[] raw)throws Exception{
  if(raw.length<1||raw.length>MAX)throw new IOException("消息长度超限");
  if(raw.length<=125)return raw;
  byte[] dict=compress(raw,true),plain=compress(raw,false);
  return (dict.length+124)/125 <= (plain.length+124)/125?dict:plain;
 }
 static int format(byte[] raw,byte[] body){
  return body==raw?3:((body[1]&32)==0?130:131);
 }
 static byte[] unpack(int v,byte[] raw)throws Exception{
  if(v==1||v==2||v==3)return raw;
  if(v!=130&&v!=131)throw new IOException("协议版本");
  Inflater z=new Inflater();
  try{
   z.setInput(raw);byte[] buf=new byte[MAX+1];int n=z.inflate(buf);
   if(v==131){
    if(!z.needsDictionary())throw new IOException("压缩字典缺失");
    z.setDictionary(SMS_DICT);
    n+=z.inflate(buf,n,buf.length-n);
   }
   if(!z.finished()||n<1||n>MAX||z.getRemaining()!=0)throw new IOException("压缩流异常");
   return Arrays.copyOf(buf,n);
  }finally{z.end();}
 }
 static byte[] fragment(int v,int id,byte[] raw,int i){
  int n=(raw.length+124)/125,len=Math.min(125,raw.length-i*125);
  return ByteBuffer.allocate(8+len).put((byte)65).put((byte)v).putInt(id).put((byte)i).put((byte)n).put(raw,i*125,len).array();
 }
}
