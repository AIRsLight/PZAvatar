require "ISUI/ISPanel"
require "ISUI/ISRadialMenu"
require "PZARich"

PZAWheel = ISRadialMenu:derive("PZAWheel")
local Wheel = PZAWheel
-- Viewpoint recognizes the radial type in the metatable chain. Use the plain
-- panel widget so its native radial drawer does not draw over the FX controls.
Wheel.instantiate=ISPanel.instantiate
Wheel.initialise=ISPanel.initialise
Wheel.createChildren=ISPanel.createChildren
local twopi, instance = math.pi*2, nil
local images = {}
local function image(name)
    local tex = images[name]
    if not tex then
        tex = getTexture("media/ui/PZA/"..name..".png")
        images[name] = tex
    end
    return tex
end
local function tr(name) return getText("UI_PZA_"..name) end
local function read(field,x,y) return PZA4Get(field,x or 0,y or 0) end
local function number(field,x,y) return tonumber(read(field,x,y)) or 0 end
local function write(id,value) return PZA4Do("set",id,value) end
local function row(title,kind,icon,id)
    return {title=title,kind=kind,icon=icon,param=id or -1}
end
local function coord(px,py)
    local distance=math.sqrt(px*px+py*py)
    if distance==0 then return 0,0 end
    local angle=math.acos(math.max(-1,math.min(1,-py/distance)))
    if px<0 then angle=twopi-angle end
    return angle/twopi,distance
end
local function iconFor(title,kind)
    local s=string.lower(title)
    if kind=="Button" then return "mouse-pointer-click" end
    if kind=="Toggle" then return "toggle-left" end
    if kind=="TwoAxisPuppet" or kind=="FourAxisPuppet" then return "crosshair" end
    if string.find(s,"hair") then return "scissors" end
    if string.find(s,"face") then return "smile" end
    if string.find(s,"clothes") then return "shirt" end
    if string.find(s,"setting") then return "settings-2" end
    if string.find(s,"body") then return "user-round" end
    if string.find(s,"hue") then return "palette" end
    if kind=="RadialPuppet" then return "sliders-horizontal" end
    return "folder"
end

local emoteNames={"Wave","Clap","Point","Cheer","Dance","Backflip","Sad","Die"}
local emoteIcons={"hand","hand","hand","sparkles","audio-waveform","rotate-ccw","smile","user-round"}

function Wheel:loadPage(id,visiting)
    if self.pages[id] then return self.pages[id] end
    if id<0 or visiting[id] then return {} end
    visiting[id]=true
    local result={}
    for i=0,number("size",id)-1 do
        local kind=read("kind",id,i)
        local title=read("title",id,i)
        local k=number("target",id,i)
        local item=row(title,kind,iconFor(title,kind),k)
        item.original=tonumber(read("icon",id,i)) or -1
        item.value=number("value",id,i)
        if k>=0 and read("paramName",k)=="VRCEmote" and (kind=="Toggle" or kind=="Button") then
            item.icon=emoteIcons[item.value] or "hand"
        end
        if kind=="SubMenu" then
            item.page=number("page",id,i)
            self:loadPage(item.page,visiting)
        elseif kind=="RadialPuppet" or kind=="TwoAxisPuppet" or kind=="FourAxisPuppet" then
            item.axes={}
            for axis=1,4 do item.axes[axis]=number("axis"..axis,id,i) end
            if item.axes[1]<0 and kind=="RadialPuppet" and k>=0 then
                item.axes[1]=k
                item.param=-1
            end
        end
        result[#result+1]=item
    end
    visiting[id]=nil
    self.pages[id]=result
    return result
end

function Wheel:home()
    self.stack={}
    self.pages={}
    self.dial=nil
    self.loading=read("loading")
    self.avatarKey=read("key")
    self.current=read("name")
    self.bits=number("bits")
    local list={}
    for i=1,8 do list[i]=row("","reserved","") end
    if self.loading=="" then
        list[1]=row(tr("Settings"),"settings","settings-2")
        list[2]=row(tr("Expressions"),"expressions","smile")
    end
    list[8]=row(tr("Avatars"),"library","circle-user-round")
    self:openPage(self.current~="" and self.current or tr("Vanilla"),list)
end

function Wheel:settings()
    local list={row(tr("Broadcast"),"broadcast","cloud")}
    if number("motions")>0 then
        list[#list+1]=row(tr("Base"),"base","toggle-left")
        local emotes={}
        local param=number("emoteParam")
        for i,name in ipairs(emoteNames) do
            if param>=0 and number("emote",i)>0 then
                local toggle=i==2 or i==4 or i==5 or i==8
                local choice=row(tr(name),toggle and "Toggle" or "Button",emoteIcons[i],param)
                choice.value=i
                emotes[#emotes+1]=choice
            end
        end
        if #emotes>0 then
            local item=row(tr("Emotes"),"SubMenu","hand")
            item.page=-2
            self.pages[-2]=emotes
            list[#list+1]=item
        end
    end
    if self.current~="" then
        list[#list+1]=row(tr("Clear"),"clear","keyboard")
        list[#list+1]=row(tr("Reset"),"confirm","rotate-ccw")
    end
    list[#list+1]=row(tr("Safety"),"safety","shield-check")
    self:openPage(tr("Settings"),list)
end

function Wheel:safety()
    local labels={"PeerAvatar","PeerAnimation","PeerLights","PeerParticles","PeerSounds"}
    local icons={"circle-user-round","person-standing","lightbulb","sparkles","volume-2"}
    local list={}
    for i,label in ipairs(labels) do
        list[i]=row(tr(label),"permission",icons[i],i-1)
    end
    self:openPage(tr("Safety"),list)
end

function Wheel:library()
    local list={row(tr("Vanilla"),"select","user-round",-1)}
    for i=0,number("count")-1 do
        local name=read("label",i)
        if number("selected")==i and read("source",i)=="" then name=read("name") end
        list[#list+1]=row(name,"select","circle-user-round",i)
    end
    list[#list+1]=row(tr("Refresh"),"refresh","refresh-cw")
    self:openPage(tr("Avatars"),list)
end

function Wheel:openPage(title,items,gate)
    local entry={title=title,items=items,gate=gate,offset=0}
    self.stack[#self.stack+1]=entry
    self:slices()
end

function Wheel:slices()
    local frame=self.stack[#self.stack]
    self.frame=frame
    local items=frame.items
    local slots={}
    local count=#items
    if count<=8 then slots=items
    else
        local pages=math.ceil(count/6)
        frame.offset=frame.offset%pages
        for i=frame.offset*6+1,math.min(count,frame.offset*6+6) do slots[#slots+1]=items[i] end
        slots[#slots+1]=row(tr("Next"),"next","chevron-right")
        slots[#slots+1]=row(tr("Previous"),"previous","chevron-left")
    end
    self.slots=slots
    self.caption=PZARich.layout(frame.title,self.width*.33,2,true)
    local labelWidth=math.min(.214*self.width,self.width*1.35/math.max(1,#slots))
    for k,item in ipairs(slots) do
        item.label=PZARich.layout(item.title,labelWidth,2,false)
        item.center=PZARich.layout(item.title,self.width*.33,3,true)
        item.rad=twopi*(k-1)/#slots
        item.wedge=image("slice"..#slots.."_"..k)
        if item.original and item.original>=0 and PZA5Icon and not item.art then
            item.art=PZA5Icon(item.original)
        end
    end
end

function Wheel:releaseDial()
    local d=self.dial
    if d and d.param>=0 then write(d.param,0) end
    self.dial=nil
    self.drag=false
    self:setCapture(false)
end
function Wheel:close()
    self:releaseDial()
    for k=#self.stack,1,-1 do
        local gate=self.stack[k].gate
        if gate then write(gate,0) end
    end
    if self.pressed then write(self.pressed,0) self.pressed=nil end
    self:removeFromUIManager()
    instance=nil
end
function Wheel:back()
    if self.dial then self:releaseDial() return end
    if #self.stack<2 then self:close() return end
    local top=table.remove(self.stack)
    if top.gate then write(top.gate,0) end
    self:slices()
end
function Wheel:hit(x,y)
    local angle,r=coord(x-self.width/2,y-self.height/2)
    if r<self.width*.215 then return 0 end
    if r>self.width*.5 or #self.slots==0 then return -1 end
    return math.floor(angle*#self.slots+.5)%#self.slots+1
end
function Wheel:action(item)
    local kind,id=item.kind,item.param
    if kind=="library" then self:library()
    elseif kind=="expressions" then
        local items=self:loadPage(0,{})
        if #items>0 then self:openPage(tr("Expressions"),items) else self.error=tr("NoMenu") end
    elseif kind=="settings" then self:settings()
    elseif kind=="safety" then self:safety()
    elseif kind=="permission" then PZA4Do("safety",id,1-number("safety",id))
    elseif kind=="base" then
        PZA4Do("base",0,1-number("base"))
        self.bits=number("bits")
    elseif kind=="broadcast" then PZA4Do("broadcast",0,1-number("broadcast"))
    elseif kind=="clear" then PZA4Do("clear",0,0) self:back()
    elseif kind=="refresh" then PZA4Do("refresh",0,0) self:back() self:library()
    elseif kind=="select" then
        if PZA4Do("select",id,0) then self:home() else self.error=tr("Error") end
    elseif kind=="confirm" then
        self:openPage(tr("ResetQ"),{row(tr("Reset"),"reset","check"),row(tr("Back"),"back","x")})
    elseif kind=="reset" then PZA4Do("reset",0,0) self:home()
    elseif kind=="back" then self:back()
    elseif kind=="next" or kind=="previous" then
        self.frame.offset=self.frame.offset+(kind=="next" and 1 or -1)
        self:slices()
    elseif kind=="SubMenu" then
        if #self.stack>=32 then return end
        local gate
        if id>=0 and write(id,item.value) then gate=id end
        self:openPage(item.title,self.pages[item.page] or {},gate)
    elseif kind=="Toggle" then
        local active=math.abs(number("paramValue",id)-item.value)<.0001
        write(id,active and 0 or item.value)
    elseif kind=="Button" then
        if read("paramName",id)=="VRCEmote" and PZA4Do("button",id,item.value) then return end
        write(id,item.value)
        self.pressed=id
        self.pressAt=getTimestampMs()
        self:setCapture(true)
    elseif kind=="pin" then
        local key=item.key
        PZA4Do((item.target.kind=="Button" and "pulse" or "pin")..key,item.target.param,item.target.value)
        self:back()
    elseif item.axes then
        self.dial=item
        if id>=0 then write(id,item.value) end
    end
end

function Wheel:adjust(x,y)
    local cx=self.width/2
    local a,r=coord(x-cx,y-cx)
    local axes=self.dial.axes
    if self.dial.kind=="RadialPuppet" then
        if r<cx*.25 then return end
        if self.drag and self.prev then
            if self.prev>.8 and a<.2 then a=1 end
            if self.prev<.2 and a>.8 then a=0 end
        end
        write(axes[1],a)
        self.prev=a
    else
        local k=math.max(r,cx*.83)
        local u,v=(x-cx)/k,(cx-y)/k
        if self.dial.kind=="TwoAxisPuppet" then
            write(axes[1],u)
            write(axes[2],v)
        else
            write(axes[1],math.max(v,0))
            write(axes[2],math.max(u,0))
            write(axes[3],math.max(-v,0))
            write(axes[4],math.max(-u,0))
        end
    end
end
function Wheel:onMouseDown(x,y)
    self.error=nil
    if self.dial then
        if self.dial.kind=="RadialPuppet" and self:hit(x,y)==0 then self:back() return true end
        self.prev=nil
        self.drag=true
        self:setCapture(true)
        self:adjust(x,y)
        return true
    end
    local selected=self:hit(x,y)
    if selected<0 then self:close()
    elseif selected==0 then self:back()
    else self:action(self.slots[selected]) end
    return true
end
function Wheel:onMouseMove(dx,dy)
    if self.dial and self.drag then self:adjust(self:getMouseX(),self:getMouseY()) end
    return true
end
function Wheel:onMouseMoveOutside(dx,dy)
    if self.drag then self:onMouseMove(dx,dy) end
end
function Wheel:onMouseUp(x,y)
    if self.pressed then
        if getTimestampMs()-self.pressAt<240 then
            PZA4Do("button",self.pressed,number("paramValue",self.pressed))
        else write(self.pressed,0) end
        self.pressed=nil
    end
    self.drag=false
    self:setCapture(false)
    return true
end
function Wheel:onMouseUpOutside(x,y) return self:onMouseUp(x,y) end
function Wheel:onMouseDownOutside(x,y) self:close() return true end
function Wheel:onRightMouseDown(x,y)
    local target=self.slots[self:hit(x,y)]
    if not self.dial and target and target.kind=="reserved" then return true end
    if not self.dial and target and (target.kind=="Button" or target.kind=="Toggle") then
        local list={}
        for i=0,1 do
            local item=row(tr("Quick").." "..(i+1),"pin","keyboard")
            item.key=i
            item.target=target
            list[#list+1]=item
        end
        self:openPage(target.title,list)
    else self:back() end
    return true
end
function Wheel:onMouseWheel(delta)
    if self.dial then
        local id=self.dial.axes[1]
        if self.dial.kind=="RadialPuppet" then
            write(id,math.max(0,math.min(1,number("paramValue",id)-delta*.01)))
        end
    elseif #self.frame.items>8 then
        self.frame.offset=self.frame.offset+(delta>0 and 1 or -1)
        self:slices()
    end
    return true
end
local function texture(panel,name,x,y,w,a,r,g,b)
    local t=image(name)
    if t then panel:drawTextureScaled(t,x-w/2,y-w/2,w,w,a,r,g,b) end
end
local function caption(panel,text,x,y)
    panel:drawTextCentre(text,x,y-getTextManager():getFontHeight(UIFont.Small)/2,.57,.92,.89,1,UIFont.Small)
end
local function active(item)
    if item.kind=="broadcast" then return number("broadcast")==1 end
    if item.kind=="permission" then return number("safety",item.param)==1 end
    if item.kind=="base" then return number("base")==1 end
    if item.kind=="select" then return number("selected")==item.param end
    if item.kind=="pin" then return number("quick",item.key)==item.target.param end
    return (item.kind=="Toggle" or item.kind=="Button") and math.abs(number("paramValue",item.param)-item.value)<.0001
end

function Wheel:drawDial(c,w)
    local d=self.dial
    local axes=d.axes
    local v=number("paramValue",axes[1])
    texture(self,"edge",c,c,.90*w,.7,.16,.37,.39)
    if d.kind=="RadialPuppet" then
        for k=0,59 do
            local a=twopi*k/60
            local filled=k/60<v
            texture(self,"disc",c+math.sin(a)*w*.396,c-math.cos(a)*w*.396,(k%5==0 and 7 or 4),
                filled and 1 or .46,.33,.94,.86)
        end
        local x,y=c+math.sin(twopi*v)*w*.396,c-math.cos(twopi*v)*w*.396
        texture(self,"disc",x,y,26,1,.33,.93,.84)
        texture(self,"disc",x,y,13,1,.04,.11,.14)
        self:drawTextCentre(math.floor(v*100+.5).."%",c,c+7,.49,1,.86,1,UIFont.Large)
        PZARich.paint(self,d.center,c,c-30,1,1,1)
        texture(self,"arrow-left",c,c+w*.146,24,1,.8,.97,.96)
    else
        local u=v
        v=number("paramValue",axes[2])
        if d.kind=="FourAxisPuppet" then
            local right,left=v,number("paramValue",axes[4])
            v=u-number("paramValue",axes[3])
            u=right-left
        end
        self:drawRect(w*.087,c,w*.826,1,.5,.4,.65,.69)
        self:drawRect(c,w*.087,1,w*.826,.5,.4,.65,.69)
        texture(self,"disc",c+u*w*.415,c-v*w*.415,22,1,.33,.93,.84)
        PZARich.paint(self,d.center,c,w*.17,1,1,1)
    end
end
function Wheel:prerender() end
function Wheel:render()
    if self.loading~=read("loading") or self.avatarKey~=read("key") then
        local failed=self.loading~="" and read("message")~=""
        self.pressed=nil
        self:home()
        if failed then self.error=tr("Error") end
    end
    local w,c=self.width,self.width/2
    local hit=self:hit(self:getMouseX(),self:getMouseY())
    texture(self,"disc",c,c,w,.94,.025,.055,.075)
    if self.dial then self:drawDial(c,w) return end
    for k,item in ipairs(self.slots) do
        local reserved=item.kind=="reserved"
        local hover=k==hit and not reserved
        local on=active(item)
        local r,g,b=.103,.157,.185
        if reserved then r,g,b=.063,.096,.118 end
        if on then r,g,b=.066,.302,.29 end
        if hover then r,g,b=.066,.416,.46 end
        if item.wedge then self:drawTextureScaled(item.wedge,0,0,w,w,1,r,g,b) end
        local x,y=c+math.sin(item.rad)*w*.352,c-math.cos(item.rad)*w*.352
        local icon=on and (item.kind=="Toggle" or item.kind=="base") and "toggle-right" or item.icon
        if on and item.kind=="select" then icon="badge-check" end
        if item.kind=="broadcast" and not on then icon="cloud-off" end
        if item.kind=="permission" then
            local s=math.floor(w*.052)
            texture(self,icon,x-s*.65,y-14,s,1,.93,.98,1)
            texture(self,on and "toggle-right" or "toggle-left",x+s*.65,y-14,s,1,on and .48 or 1,on and 1 or .7,on and .79 or .49)
        elseif item.art then
            local s=math.floor(w*.083)
            self:drawTextureScaled(item.art,x-s/2,y-16-s/2,s,s,1,1,1,1)
            if on then
                texture(self,"disc",x+s*.44,y-16+s*.35,18,1,.02,.20,.21)
                texture(self,"check",x+s*.44,y-16+s*.35,14,1,.55,1,.86)
            end
        elseif not reserved then texture(self,icon,x,y-14,math.floor(w*.057),1,on and .48 or .88,1,on and .79 or .99) end
        PZARich.paint(self,item.label,x,y+(item.art and 21 or 15),.96,.995,1)
        if item.kind=="SubMenu" or item.kind=="library" or item.kind=="expressions" or item.kind=="settings" or item.kind=="safety" then
            texture(self,"disc",c+math.sin(item.rad)*w*.462,c-math.cos(item.rad)*w*.462,5,.94,.38,.89,.84)
        end
    end
    texture(self,"edge",c,c,w*.407,.92,.27,.79,.73)
    local target=self.slots[hit]
    if target and target.kind=="reserved" then target=nil end
    if hit==0 then
        texture(self,#self.stack==1 and "x" or "arrow-left",c,c-21,28,1,1,1,1)
        caption(self,#self.stack==1 and tr("Close") or tr("Back"),c,c+16)
    else
        local sub=number("bits").." / 256"
        if #self.frame.items>8 then sub=(self.frame.offset+1).." / "..math.ceil(#self.frame.items/6) end
        if target and (target.kind=="Toggle" or target.kind=="Button") then
            sub=active(target) and tr("On") or tr("Off")
            if read("shared",target.param)=="1" then sub=sub.."  /  "..tr("Sync")
            elseif read("writable",target.param)=="1" then sub=sub.."  /  "..tr("Local") end
        elseif target and target.kind=="base" and number("motionNet")==0 then sub=tr("Local")
        elseif target and (target.kind=="broadcast" or target.kind=="base" or target.kind=="permission") then sub=active(target) and tr("On") or tr("Off")
        elseif target and target.kind=="RadialPuppet" then
            sub=math.floor(number("paramValue",target.axes[1])*100+.5).."%"
        end
        PZARich.paint(self,target and target.center or self.caption,c,c-11,1,1,1)
        caption(self,self.error or self.loading~="" and tr("Loading") or sub,c,c+w*.091)
    end
end

function Wheel.show()
    if instance then instance:close() return end
    local w,h=getPlayerScreenWidth(0),getPlayerScreenHeight(0)
    local size=math.floor(math.min(568,w*.94,h*.90))
    local x=getPlayerScreenLeft(0)+math.floor((w-size)*.5)
    local y=getPlayerScreenTop(0)+math.floor((h-size)*.5)
    local panel=ISPanel.new(Wheel,x,y,size,size)
    panel:initialise()
    panel:setForceCursorVisible(true)
    panel.ignoreAim=true
    panel.disableJoypadNavigation=true
    panel.playerNum=0
    panel.moveWithMouse=false
    panel:home()
    panel:addToUIManager()
    panel:setAlwaysOnTop(true)
    instance=panel
end

local function keypress(key)
    if instance and key==Keyboard.KEY_ESCAPE then instance:close() return end
    if not PZA4Get or not PZA4Do or not getSpecificPlayer(0) then return end
    if getCore():isDoingTextEntry() then return end
    if key<=0 then return end
    if getCore():getKey("PZA_Radial")==key then Wheel.show()
    elseif getCore():getKey("PZA_Quick1")==key then PZA4Do("quick",0,0)
    elseif getCore():getKey("PZA_Quick2")==key then PZA4Do("quick",1,0) end
end
local function hide()
    if instance then instance:close() end
end
Events.OnKeyPressed.Add(keypress)
Events.OnMainMenuEnter.Add(hide)
if Events.OnPlayerDeath then Events.OnPlayerDeath.Add(hide) end
