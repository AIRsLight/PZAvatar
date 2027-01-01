if not isServer() then return end
require "PZAProtocol"
local protocol = PZAProtocol
local snapshots = {}

-- Base appends b, a synthetic emote appends bi. Keep the intersection so
-- repeated changes cannot gradually shift the original parameter schema.
local function possibleCores(schema,prior)
    local raw = schema=="-" and "" or schema
    local cores = {}
    local function keep(value)
        if not prior or prior[value] then cores[value]=true end
    end
    keep(raw)
    if string.sub(raw,-1)=="b" then keep(string.sub(raw,1,-2)) end
    if string.sub(raw,-2)=="bi" then keep(string.sub(raw,1,-3)) end
    for core in pairs(cores) do return cores end
end

local function command(module,action,player,args)
    if module ~= protocol.module or not player then return end
    local id = player:getOnlineID()
    if id < 0 or id > 32767 then return end
    local now = getTimestampMs()
    local owner = player:getUsername()
    local s = snapshots[id]
    if not s or s.owner ~= owner then
        s = {owner=owner, nextSend=0, nextQuery=0, seen=now}
        snapshots[id] = s
    end
    if action == "query" then
        if now < s.nextQuery then return end
        s.nextQuery = now + 3000
        for other,state in pairs(snapshots) do
            if other ~= id and state.packet and now-state.seen < 15000 then
                sendServerCommand(player,protocol.module,"state",state.packet)
            end
        end
    elseif action == "state" then
        if now < s.nextSend or not protocol.accept(args,false) then return end
        if not s.packet or s.packet.key ~= args.key then
            s.cores = possibleCores(args.schema)
        elseif s.packet.schema ~= args.schema then
            local cores = possibleCores(args.schema,s.cores)
            if not cores then return end
            s.cores = cores
        end
        s.nextSend = now + 72
        s.seen = now
        local packet = {key=args.key, schema=args.schema, data=args.data, id=id, owner=owner}
        s.packet = packet
        sendServerCommand(protocol.module,"state",packet)
    end
end

local function expire()
    local now = getTimestampMs()
    for id,s in pairs(snapshots) do
        if now-s.seen > 18000 then snapshots[id]=nil end
    end
end
Events.OnClientCommand.Add(command)
Events.EveryOneMinute.Add(expire)
