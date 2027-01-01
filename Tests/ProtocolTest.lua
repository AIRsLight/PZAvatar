local key = string.rep("0",64)
local function check(schema,data,ok)
    local args = {key=key,schema=schema,data=data}
    local count=sent
    now=now+100
    receive("PZAvatar4","state",player,args)
    if ok then
        assert(sent==count+1 and last.id==7 and last.owner=="a" and last.data==data,"relay")
    else
        assert(sent==count,"server must reject")
    end
    args.id=7
    args.owner="a"
    assert(PZAProtocol.accept(args,true)==ok,"client budget check")
end
check(string.rep("b",8)..string.rep("i",16)..string.rep("f",15),string.rep("00",32),true)
check(string.rep("b",9)..string.rep("i",16)..string.rep("f",15),string.rep("00",33),false)
check(string.rep("b",257),string.rep("00",32),false)
check(string.rep("f",33),string.rep("00",32),false)
check("f","80",false)
check("bf","0001",false)
check("b","02",false)
check("i","zz",false)
check("x","00",false)
check("ff","01",false)
check("b","0000",false)
check("f","",false)
local old=last.data
local n=sent
now=now+100
receive("PZAvatar4","state",player,{key=key,schema="i",data="00",id=9})
assert(sent==n,"claimed player")
receive("PZAvatar4","query",peer,{})
assert(sent==n+1 and last.id==7 and last.data==old,"last known good")
now=now+19000
expire()
receive("PZAvatar4","query",peer,{})
assert(sent==n+1,"expired snapshot")
local function packet(schema,data,accept)
    local before=sent
    now=now+110
    receive("PZAvatar4","state",player,{key=key,schema=schema,data=data})
    assert(sent==before+(accept and 1 or 0),"motion packet "..schema)
end
packet("if","0000",true)
packet("ifb","000001",true)
packet("ifbi","00000b00",true)
packet("if","0700",true)
packet("ifbb","000000",false)
packet("ff","0700",false)
key=string.rep("1",64)
packet("bi","0a00",true)
packet("-","-",true)
packet("b","01",true)
packet("bb","01",false)
return "256 accepted, 257 rejected, motion flags, schema drift, corrupt, impersonation, late join, expiry"
