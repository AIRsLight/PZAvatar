require "PZAProtocol"
local protocol = PZAProtocol
local last, nextCheck, pulse, query = "", 0, 0, true
local active = false
local function start()
    active = true
    last, nextCheck, pulse, query = "", 0, 0, true
    if PZA4Do then
        PZA4Do("session",0,1)
        PZA4Do("flush",0,0)
        PZA4Do("refresh",0,0)
    end
end

local function stop()
    active = false
    if PZA4Do then
        PZA4Do("session",0,0)
        PZA4Do("flush",0,0)
    end
end

local function tick()
    if not active or not PZA4Do or not PZA4Get then return end
    local player = getSpecificPlayer(0)
    if not player then return end
    PZA4Do("tick",0,0)
    if not isClient() then return end
    local now = getTimestampMs()
    if now < nextCheck then return end
    nextCheck = now + 100
    if query then
        sendClientCommand(player,protocol.module,"query",{})
        query = false
    end
    local snapshot = PZA4Get("state",0,0)
    if snapshot == last and now < pulse then return end
    local key,schema,data = string.match(snapshot,"^([^:]+):([^:]+):([^:]+)$")
    if not protocol.valid(key,schema,data) then return end
    last = snapshot
    pulse = now + 4000
    sendClientCommand(player,protocol.module,"state",{key=key,schema=schema,data=data})
end

local function receive(module, action, args)
    if module ~= protocol.module or action ~= "state" or not PZA4Remote or not isClient() then return end
    if not protocol.accept(args,true) then return end
    local player = getSpecificPlayer(0)
    if player and player:getOnlineID() ~= args.id then
        PZA4Remote(args.id,args.owner,args.key,args.schema,args.data)
    end
end
Events.OnGameStart.Add(start)
Events.OnTick.Add(tick)
Events.OnServerCommand.Add(receive)
Events.OnMainMenuEnter.Add(stop)
if Events.OnDisconnect then Events.OnDisconnect.Add(stop) end
