local localPlayer={getOnlineID=function() return 1 end}
function getSpecificPlayer() return localPlayer end
function isClient() return true end
Events.OnGameStart={Add=function(f) startClient=f end}
Events.OnTick={Add=function(f) clientTick=f end}
Events.OnServerCommand={Add=function(f) fromServer=f end}
Events.OnDisconnect={Add=function(f) disconnect=f end}
local now=500
function getTimestampMs() now=now+110 return now end
sentPackets=0
function sendClientCommand(player,module,command,args)
    assert(player==localPlayer and module==PZAProtocol.module,"sender")
    sentPackets=sentPackets+1
    if command=="state" then latest=args end
end
