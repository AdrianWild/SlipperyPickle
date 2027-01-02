# Reference: the Pineapple payload's probe-request fingerprint script (v20261211-rc9), verbatim.
# tests/run_tests.sh checks that Wifi80211 builds the same fingerprint text for every frame.
# Vars: H  = the probe-request frame as one lowercase hex string (accumulated from tcpdump -xx);
#       sa = source MAC; rtl = radiotap-header length; hx(c) = one hex digit -> 0..15;
#       b(H,p) = the byte at offset p of H; lo/hi = the two sequence-control bytes; seq = seqno.
function hx(c){ return index("0123456789abcdef", tolower(c)) - 1 }
function b(H,p,  s){ s=substr(H,p*2+1,2); if(length(s)<2) return -1; return hx(substr(s,1,1))*16 + hx(substr(s,2,1)) }
function finish(  rtl,p,total,tag,len,order,caps,fp,lo,hi,seq){
  if(sa=="" || H=="") return
  rtl=b(H,2)+b(H,3)*256; p=rtl+24; total=int(length(H)/2); order=""; caps=""
  # 802.11 sequence number: Sequence Control is 2 bytes at header offset 22-23 (LE);
  # the top 12 bits are the frame seqno, which keeps incrementing across a MAC change
  # (Vanhoef 2016). Written per-MAC to SEQF (latest wins) for manual rotation analysis.
  lo=b(H,rtl+22); hi=b(H,rtl+23)
  if(lo>=0 && hi>=0 && SEQF!=""){ seq=int((lo + hi*256)/16); print toupper(sa) "|" seq >> SEQF; seqn++
    # SEQF is append-only (one line per probe-request); bound it so it can't fill tmpfs/RAM.
    # Only the latest line per MAC is ever read, so keeping the last 300 is plenty.
    if(seqn>=800){ close(SEQF); system("tail -n 300 " SEQF " > " SEQF ".t 2>/dev/null && mv " SEQF ".t " SEQF); seqn=0 }
    else fflush(SEQF) }
  while(p+2<=total){ tag=b(H,p); len=b(H,p+1); if(tag<0||len<0) break; if(p+2+len>total) break
    if(tag!=0) order=order tag ","
    if(tag==1||tag==45||tag==50||tag==127||tag==191||tag==255||tag==221) caps=caps tag ":" substr(H,(p+2)*2+1,len*2) ";"
    p=p+2+len }
  if(order=="") return
  fp="O:" order "#" caps
  if(seenfp[sa]==fp) return
  seenfp[sa]=fp; print toupper(sa) "|" fp; fflush()
}
/Probe Request/ && /SA:/ { finish(); sa=""; H=""; if(match($0,/SA:[0-9a-fA-F:]+/)){ s=substr($0,RSTART+3,RLENGTH-3); gsub(/:/,"",s); sa=s } next }
/0x[0-9a-fA-F]+:/ { line=$0; sub(/^.*0x[0-9a-fA-F]+:[ \t]*/,"",line); gsub(/[^0-9a-fA-F]/,"",line); H=H tolower(line); next }
END{ finish() }
