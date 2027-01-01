startClient()
clientTick()
assert(sentPackets==2,"query and state")
assert(latest and #latest.schema==65 and #latest.data==52,"SDK sync packet")
local p=PZAProtocol
assert(p.accept(latest,false),"mixed snapshot")
assert(PZA4Remote(11,"peer",latest.key,latest.schema,latest.data),"real remote hook")
local raw=PZA4Remote
local calls=0
PZA4Remote=function(...)
    calls=calls+1
    return raw(...)
end
local function feed(schema,data,id)
    fromServer(p.module,"state",{key=latest.key,schema=schema,data=data,id=id,owner="peer"})
end
feed(string.rep("f",33),string.rep("00",33),11)
feed(string.rep("b",257),string.rep("00",32),11)
feed(latest.schema,latest.data,1)
assert(calls==0,"blocked before Java")
feed(latest.schema,latest.data,11)
assert(calls==1,"approved before Java")
PZA4Remote=raw
PZA4Do("broadcast",0,0)
clientTick()
assert(latest.key=="none" and latest.schema=="-" and latest.data=="-","return to original")
PZA4Do("broadcast",0,1)
clientTick()
assert(latest.key~="none","share again")
disconnect()
local count=sentPackets
clientTick()
assert(count==sentPackets,"session cleanup")
return "query, real mixed snapshot, client budget, local echo, share opt-out, disconnect"
