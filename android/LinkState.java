package lab.smsnas;
enum LinkState {
 OFF("等待实验网"), LAB("6G 实验网"), WAIT("ACN 待确认"), SOLO("ACN 仅本机"), ACN("ACN 已连接");
 final String title;
 LinkState(String s){title=s;}
 static LinkState classify(boolean home,boolean address,String group,String active,boolean member,boolean revoked){
  if(!home)return OFF;
  if(group.isEmpty()||revoked)return LAB;
  if(!address||!group.equals(active))return WAIT;
  return member?ACN:SOLO;
 }
}
