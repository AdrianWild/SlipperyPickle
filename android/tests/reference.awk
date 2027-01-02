# Reference byte rules, verbatim from the SlipperyPickle Pineapple payload v20261211-rc9 (tracker + devtype).
# tests/run_tests.sh checks that the Java port gives the same answer for every input.
# one hex byte "A7" -> 167 (busybox awk has no strtonum); -1 if not hex
function hb(s,  a,b){ a=index("0123456789ABCDEF",substr(s,1,1)); b=index("0123456789ABCDEF",substr(s,2,1))
  if(a==0||b==0) return -1; return (a-1)*16+(b-1) }
# blue5 stores svcd as raw advertising structures: <len><0x16><uuid LE><data>... Return the
# data of the structure for 16-bit service UUID u (e.g. "FD5A"), or "NONE" if absent.
function sdata(svcd,u,  p,n,len,uu){ p=1; n=length(svcd)
  while(p+5<=n){ len=hb(substr(svcd,p,2)); if(len<1) break
    if(substr(svcd,p+2,2)=="16" && len>=3){ uu=substr(svcd,p+6,2) substr(svcd,p+4,2)
      if(uu==u) return substr(svcd,p+8,(len-3)*2) }
    p=p+2+len*2 }
  return "NONE" }
# svc16 is a comma list of advertised 16-bit service UUIDs, e.g. "FEF3" or "1105,110A"
function has16(svc16,u){ return index("," svc16 ",", "," u ",")>0 }
# Location-tracker tags. Byte rules follow the AirGuard app (Heinrich et al., arXiv 2202.11813;
# github.com/seemoo-lab/AirGuard) and the Apple/Google DULT draft (service data 0xFCB2).
# "[separated]" = the tag reports it is away from its owner (it keeps one address for about a day).
function tracker(mfr,svcd,svc16,  ln,st,dt,sep,d,b0){
  if(substr(mfr,1,6)=="4C0012" && length(mfr)>=10){        # Apple Find My (offline finding)
    ln=substr(mfr,7,2); st=hb(substr(mfr,9,2)); if(st<0) return ""
    dt=int(st/16)%4; sep=(ln=="19")                       # (status & 0x30)>>4; len 0x19 = separated
    if(dt==1) return "AirTag" (sep?" [separated]":"")
    if(dt==2) return "FindMy-tag" (sep?" [separated]":"") # third-party Find My accessory
    return "" }                                           # 0 = iPhone/Mac, 3 = AirPods: not tags
  d=sdata(svcd,"FD5A")                                    # Samsung SmartTag: data[0] & 0xF8 == 0x10
  if(d!="NONE"){ b0=hb(substr(d,1,2)); if(b0>=0 && int(b0/8)==2) return "SmartTag" }
  d=sdata(svcd,"FEED"); if(substr(d,1,4)=="0200") return "Tile"
  if(has16(svc16,"FE33")) return "Chipolo"
  if(has16(svc16,"FA25") || sdata(svcd,"FA25")!="NONE") return "Pebblebee"
  d=sdata(svcd,"FEAA")                                    # Google Find My Device network frames
  if(substr(d,1,2)=="40") return "Google-FMDN"
  if(substr(d,1,2)=="41") return "Google-FMDN [separated]"
  d=sdata(svcd,"FCB2")            # DULT draft: data = network-id byte, then a byte whose lowest
  if(d!="NONE"){ b0=hb(substr(d,3,2))   #   bit is 1 near the owner and 0 when separated from them
    return "DULT-tag" ((length(d)>=4 && b0>=0 && b0%2==0) ? " [separated]" : "") }
  return "" }
function devtype(mfr,svcd,svc16,  t,id){
  mfr=toupper(mfr); svcd=toupper(svcd); svc16=toupper(svc16)
  t=tracker(mfr,svcd,svc16); if(t!="") return t
  if(substr(mfr,1,4)=="4C00"){ t=substr(mfr,5,2)
    if(t=="02")return "AppleBeacon"; if(t=="05")return "AirDrop"
    if(t=="07"){                           # proximity pairing: 07 19 01 <model id, 2 bytes> ...
      if(substr(mfr,7,4)=="1901"){ id=substr(mfr,11,4)
        if(id=="0F20")return "AirPods 2"; if(id=="1320")return "AirPods 3"; if(id=="0E20")return "AirPods Pro"
        if(id=="1420")return "AirPods Pro 2"; if(id=="0A20")return "AirPods Max" }
      return "AirPods" }
    if(t=="09"||t=="0A")return "AirPlay"; if(t=="0C")return "Handoff"
    if(t=="0F")return "NearbyAction"; if(t=="10")return "iPhone/Nearby"; if(t=="12")return "iDevice/FindMy"
    return "Apple" }
  if(substr(mfr,1,4)=="7500") return "Samsung"
  if(substr(mfr,1,4)=="0600") return "Microsoft"
  if(substr(mfr,1,4)=="027D"||substr(mfr,1,4)=="7D02") return "Huawei"
  if(substr(mfr,1,4)=="8F03"||substr(mfr,1,4)=="038F") return "Xiaomi"
  if(sdata(svcd,"FE95")!="NONE" || has16(svc16,"FE95")) return "Xiaomi/Mi"
  if(sdata(svcd,"FE2C")!="NONE" || has16(svc16,"FE2C")) return "FastPair"
  if(sdata(svcd,"FD6F")!="NONE" || has16(svc16,"FD6F")) return "ExposureNotif"
  if(sdata(svcd,"FEAA")!="NONE") return "Eddystone"
  if(sdata(svcd,"FD69")!="NONE" || has16(svc16,"FD69")) return "Samsung-OfflineFind"
  if(sdata(svcd,"FD5A")!="NONE" || has16(svc16,"FD5A")) return "Samsung"
  return ""
}
BEGIN{FS="	"} { print tracker($1,$2,$3) "|" devtype($1,$2,$3) }
