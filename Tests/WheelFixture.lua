function isServer() return false end
function require() end
function getTexture(path) return path end
function getPlayerScreenWidth() return 1920 end
function getPlayerScreenHeight() return 1080 end
function getPlayerScreenLeft() return 0 end
function getPlayerScreenTop() return 0 end
function getSpecificPlayer() return true end
function getTimestampMs() return 1000 end
keyBinding={}
Keyboard={KEY_F8=66,KEY_ESCAPE=1}
local tm={MeasureStringX=function(self,f,s) return measure(f,s) end,getFontHeight=function(self,f) return metric(f) end}
local core={getKey=function(self,key) if key=="PZA_Radial" then return 66 elseif key=="PZA_Quick1" then return 78 end return 0 end,isDoingTextEntry=function() return false end}
function getCore() return core end
function getTextManager() return tm end
UIFont={Small=1,Medium=2,Large=3}
Events={OnKeyPressed={Add=function(f) press=f end},OnMainMenuEnter={Add=function(f) hide=f end}}
ISPanel={}
function ISPanel:derive(name) self.__index=self return setmetatable({Type=name},self) end
function ISPanel:new(x,y,w,h) self.__index=self return setmetatable({width=w,height=h,x=x,y=y,mx=-1,my=-1},self) end
ISRadialMenu=ISPanel:derive("ISRadialMenu")
function ISPanel:initialise() end
function ISPanel:setForceCursorVisible() end
function ISPanel:addToUIManager() openPanel=self end
function ISPanel:setAlwaysOnTop() end
function ISPanel:removeFromUIManager() openPanel=nil end
function ISPanel:setCapture() end
function ISPanel:getMouseX() return self.mx end
function ISPanel:getMouseY() return self.my end
function ISPanel:drawTextureScaled(...) paint(...) end
function ISPanel:drawRect(...) rect(...) end
function ISPanel:drawText(...) label(...) end
function ISPanel:drawTextCentre(s,x,y,r,g,b,a,f) label(s,x-measure(f,s)/2,y,r,g,b,a,f) end
