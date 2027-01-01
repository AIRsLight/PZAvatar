function isServer() return true end
function require() end
now = 0
function getTimestampMs() return now end
Events = {OnClientCommand={Add=function(f) receive=f end}, EveryOneMinute={Add=function(f) expire=f end}}
player = {getUsername=function() return "a" end, getOnlineID=function() return 7 end}
peer = {getUsername=function() return "b" end, getOnlineID=function() return 9 end}
sent = 0
function sendServerCommand(a,b,c,d)
    sent=sent+1
    last=d or c
end
