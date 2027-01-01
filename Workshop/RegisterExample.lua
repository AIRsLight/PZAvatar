-- Optional example for an enabled mod with a nonstandard asset location.
-- Install as 42/media/lua/client/MyAvatarPack.lua in that mod.
-- The standard media/PZAvatarBridge/avatars directory needs no Lua code.
Events.OnGameStart.Add(function()
    if PZARegisterAvatar then
        local ok = PZARegisterAvatar("MyAvatarPack", "media/models/MyAvatar.pza", "My Avatar")
        if not ok then print("[MyAvatarPack] Cannot register MyAvatar.pza") end
    end
end)
