PZAProtocol = {}
local protocol = PZAProtocol
protocol.module = "PZAvatar4"
protocol.maxBits = 256

local function hex(s)
    return type(s) == "string" and string.find(s, "[^0-9a-f]") == nil
end

function protocol.valid(key, schema, data)
    if key == "none" then return schema == "-" and data == "-" end
    if type(key) ~= "string" or #key ~= 64 or not hex(key) then return false end
    if schema == "-" then return data == "-" end
    if type(schema) ~= "string" or #schema < 1 or #schema > 256 then return false end
    if type(data) ~= "string" or #data < 2 or #data > 64 or not hex(data) then return false end
    local bits = 0
    for i=1,#schema do
        local t = string.sub(schema,i,i)
        if t == "b" then bits = bits + 1
        elseif t == "i" or t == "f" then bits = bits + 8
        else return false end
        if bits > 256 then return false end
    end
    if #data ~= math.ceil(bits/8)*2 then return false end
    local bytes = {}
    for i=1,#data,2 do
        bytes[#bytes+1] = tonumber(string.sub(data,i,i+1),16)
        if bytes[#bytes] == nil then return false end
    end
    if bits % 8 > 0 and bytes[#bytes] >= 2^(bits%8) then return false end
    -- Floats use the signed interval -127..127. Packed fields can cross bytes.
    local at = 0
    for i=1,#schema do
        local t = string.sub(schema,i,i)
        if t == "f" then
            local j = 1 + math.floor(at/8)
            local value = math.floor((bytes[j]+256*(bytes[j+1] or 0)) / 2^(at%8)) % 256
            if value == 128 then return false end
        end
        at = at + (t == "b" and 1 or 8)
    end
    return true
end

function protocol.accept(args, fromServer)
    if type(args) ~= "table" then return false end
    for k,_ in pairs(args) do
        if k ~= "key" and k ~= "schema" and k ~= "data" then
            if not fromServer or (k ~= "id" and k ~= "owner") then return false end
        end
    end
    if fromServer then
        if type(args.owner) ~= "string" or #args.owner > 128 then return false end
        if type(args.id) ~= "number" or args.id < 0 or args.id > 32767 or args.id ~= math.floor(args.id) then return false end
    end
    return protocol.valid(args.key,args.schema,args.data)
end
