assert(PZA4Do("reset",0,0) and PZA4Do("broadcast",0,1),"test defaults")
press(66)
local w=openPanel
assert(w and #keyBinding==4,"open and bind")
assert(isPopup(w),"Viewpoint must release the mouse")
local function index(title)
    local names=""
    for k,v in ipairs(w.slots) do
        if v.title==title then return k end
        names=names..v.title.."|"
    end
    error(title.." missing in "..names)
end
local function hover(title)
    local k=index(title)
    local v=w.slots[k]
    w.mx=w.width/2+math.sin(v.rad)*w.width*.35
    w.my=w.height/2-math.cos(v.rad)*w.height*.35
    assert(w:hit(w.mx,w.my)==k,"sector")
    return v
end
local function click(title)
    local item=hover(title)
    w:onMouseDown(w.mx,w.my)
    w:onMouseUp(w.mx,w.my)
    return item
end
local function capture(name) w:render() finish(name) end
local checked=0
local function verifyPages()
    local seen={}
    local function verify(id)
        if id<0 or seen[id] then return end
        seen[id]=true
        local original=tonumber(PZA4Get("size",id,0)) or 0
        local items=w.pages[id]
        assert(items and #items==original,"missing or injected menu control")
        for j=0,original-1 do
            local item=items[j+1]
            assert(item.kind==PZA4Get("kind",id,j) and item.title==PZA4Get("title",id,j),"control order")
            assert(item.original==tonumber(PZA4Get("icon",id,j)),"control icon")
            local target=tonumber(PZA4Get("target",id,j))
            assert(item.param==target or (item.kind=="RadialPuppet" and item.axes[1]==target),"control parameter")
            assert(item.value==tonumber(PZA4Get("value",id,j)),"control value")
            if item.kind=="SubMenu" then
                assert(item.page==tonumber(PZA4Get("page",id,j)),"submenu")
                verify(item.page)
            end
            checked=checked+1
        end
    end
    verify(0)
end
assert(w.bits==205,"SDK bits")
assert(#w.slots==8 and w.slots[1].kind=="settings" and w.slots[2].kind=="expressions" and w.slots[8].kind=="library","layout")
for k=3,7 do
    local t=w.slots[k]
    assert(t.kind=="reserved" and t.title=="","empty")
    w:action(t)
    assert(#w.stack==1 and w.dial==nil,"reserved")
end
hover(getText("UI_PZA_Expressions"))
assert(w.mx>284 and w.my<284,"upper-right")
capture("main")
if tonumber(PZA4Get("count",0,0))==9 then
    local names={}
    local original=PZA4Get("name",0,0)
    for k=0,8 do
        local label=PZA4Get("label",k,0)
        assert(label~="" and not names[label],"unique avatar label")
        names[label]=true
        w:library()
        if k>=5 then click(getText("UI_PZA_Next")) end
        if k==0 then capture("library1") elseif k==5 then capture("library2") end
        click(label)
        assert(tonumber(PZA4Get("selected",0,0))==k,"switch avatar")
        w:loadPage(0,{})
        verifyPages()
    end
    w:library()
    click(original)
    assert(PZA4Get("name",0,0)==original and tonumber(PZA4Get("selected",0,0))==0,"switch back")
end
click(getText("UI_PZA_Settings"))
local state=PZA4Get("state",0,0)
click(getText("UI_PZA_Safety"))
capture("safety")
for i,label in ipairs({"PeerAvatar","PeerAnimation","PeerLights","PeerParticles","PeerSounds"}) do
    assert(PZA4Get("safety",i-1,0)=="1","defaults enabled")
    click(getText("UI_PZA_"..label))
    assert(PZA4Get("safety",i-1,0)=="0" and state==PZA4Get("state",0,0),"private peer option")
    if i==3 then capture("safety-mixed") end
    click(getText("UI_PZA_"..label))
end
w:back()
local body=tonumber(PZA4Get("motions",0,0))>0
if body then
    assert(PZA4Get("base",0,0)=="0","Base starts off")
    click(getText("UI_PZA_Base"))
    assert(PZA4Get("base",0,0)=="1","enable Base")
    capture("settings")
    assert(PZA4Do("select",0,0) and PZA4Get("base",0,0)=="1","Base restored")
    click(getText("UI_PZA_Base"))
    click(getText("UI_PZA_Emotes"))
    local wave=click(getText("UI_PZA_Wave"))
    assert(tonumber(PZA4Get("paramValue",wave.param,0))==1 and sampleMotion()~="","wave pulse")
    local clap=click(getText("UI_PZA_Clap"))
    assert(tonumber(PZA4Get("paramValue",clap.param,0))==2 and sampleMotion()~="","clap toggle")
    capture("emotes")
    click(getText("UI_PZA_Clap"))
    assert(tonumber(PZA4Get("paramValue",clap.param,0))==0,"clap reset")
    local dance=click(getText("UI_PZA_Dance"))
    assert(dance.kind=="Toggle" and sampleMotion()~="","dance")
    capture("dance")
    click(getText("UI_PZA_Dance"))
    assert(tonumber(PZA4Get("paramValue",dance.param,0))==0,"dance reset")
    w:back()
end
click(getText("UI_PZA_Broadcast"))
assert(PZA4Get("state",0,0)=="none:-:-","broadcast disabled")
click(getText("UI_PZA_Broadcast"))
assert(PZA4Get("state",0,0)~="none:-:-","broadcast enabled")
w:back()
click(getText("UI_PZA_Expressions"))
if checked==0 then verifyPages() end
if body then
    local pose,emote
    for _,page in pairs(w.pages) do
        for _,it in ipairs(page) do
            local name=PZA4Get("paramName",it.param,0)
            if name=="CC2/Locomotion/Pose" and it.value==1 then pose=it end
            if it.kind=="SubMenu" and it.page==-2 then emote=it end
        end
    end
    assert(pose and not emote,"ABT only in original avatar menu")
    w:action(pose)
    local activePose=sampleMotion()
    assert(activePose~="" and not string.find(activePose,"EMOTE"),"fixed pose "..activePose)
    w:action(pose)
    local cleared=sampleMotion()
    assert(cleared=="","pose cleared "..cleared)
end
hover("clothes")
capture("avatar")
click("clothes")
hover("Lunamia")
capture("clothes")
click("Lunamia")
local coat=hover(coatLabel)
capture("toggle")
click(coatLabel)
capture("coatOff")
assert(tonumber(PZA4Get("paramValue",coat.param,0))==0,"coat off")
w:onRightMouseDown(w.mx,w.my)
w:action(w.slots[1])
press(78)
assert(tonumber(PZA4Get("paramValue",coat.param,0))==1,"coat on")
w:back()
click("ARIETTA")
local enable=click(enableLabel)
assert(tonumber(PZA4Get("paramValue",enable.param,0))==1,"arietta selected")
w:back()
hover("ARIETTA")
capture("arietta")
local urban=click("urbanCode")
assert(tonumber(PZA4Get("paramValue",urban.param,0))==3,"urban selected")
capture("urban")
PZA4Do("set",urban.param,0)
w:back()
click("Hair_Change")
hover("Front")
capture("hair")
click("Front")
hover("Patsun")
capture("front")
click("Patsun")
local c=w.width/2
w:onMouseDown(c,c*1.80)
w:onMouseUp(c,c*1.80)
assert(math.abs(tonumber(PZA4Get("paramValue",w.dial.axes[1],0))-.5)<.001,"scrub")
capture("dial")
w:back()
w:home()
local list={}
for i=1,10 do list[i]={kind="Toggle",title="test "..i,icon="check",param=0,value=1} end
list[1].title=richLabel
list[2].title=hairLabel
list[3].title=eyeLabel
list[4].title="<u>Preset</u> 04"
list[5].title="Glasses"
list[6].title="Hair pin"
w:openPage("Test",list)
hover(list[1].title)
capture("rich")
w:onMouseWheel(1)
assert(w.frame.offset==1,"pagination")
w:back()
PZA4Do("reset",0,0)
press(1)
assert(openPanel==nil,"close")
return checked.." original controls, menu hierarchy, coat toggle, quick slot, dial, rich text, paging, reset, close"
