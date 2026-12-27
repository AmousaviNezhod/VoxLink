#include <cassert>
#include <iostream>
#include <thread>
#include "jitter_buffer.h"
#include "ring_buffer.h"
#include "protocol.h"
using namespace voxlink;
int main(){
    static_assert(sizeof(AudioHeader)==15);
    static_assert(sizeof(AnnounceHeader)==24);
    PerStreamJitterBuffer q(20);
    uint8_t b=42;
    auto push=[&](uint32_t seq){ q.push(seq,seq*20,&b,1); };
    push(2); push(1); push(2); push(4); push(5);
    bool plc=false;
    JitterFrame f;
    assert(q.pop(f,plc) && f.sequence==1);
    assert(q.pop(f,plc) && f.sequence==2);
    f={};
    assert(!q.pop(f,plc) && plc && f.payloadSize==1 && f.sequence==4);
    assert(q.pop(f,plc) && f.sequence==4);
    assert(q.pop(f,plc) && f.sequence==5);
    std::this_thread::sleep_for(std::chrono::milliseconds(390));
    push(1); push(2); push(3); push(4);
    assert(q.pop(f,plc) && f.sequence==1);
    RingBuffer rb(8192);
    uint8_t src[1920]{},dst[1920]{};
    for(int i=0;i<5000;++i){
        src[1919]=uint8_t(i);
        assert(rb.write(src,1920)==1920);
        assert(rb.read(dst,1920)==1920 && !memcmp(src,dst,1920));
    }
    std::cout<<"Headers, reorder, duplicate, FEC peek, restart and ring wrap passed.";
}
