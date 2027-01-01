if isServer() then return end
require "keyBinding"
for _,entry in ipairs(keyBinding) do
    if entry.value == "PZA_Radial" then return end
end
table.insert(keyBinding,{value="[PZ Avatar]"})
table.insert(keyBinding,{value="PZA_Radial",key=Keyboard.KEY_F8})
table.insert(keyBinding,{value="PZA_Quick1",key=0})
table.insert(keyBinding,{value="PZA_Quick2",key=0})
