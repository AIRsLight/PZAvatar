UIFont={Small=1,Medium=2,Large=3}
local tm={getFontHeight=function(self,font) return font*6+9 end,MeasureStringX=function(self,font,text) return #text*(font*2+7) end}
function getTextManager() return tm end
local rich=PZARich
local runs=rich.parse("<color=#FF5522><b>换装</b> Off</color><br><size=130%><u>帽子</u></size><i>Left</i>")
assert(#runs==5,"rich content "..tostring(#runs))
assert(runs[1].s=="换装" and runs[1].style.b and runs[1].style.color[1]==1,"bold color")
assert(not runs[2].style.b and runs[2].style.color[3]<.2,"nested")
assert(runs[3].newline and runs[4].style.u and runs[4].style.size>1.2,"line size")
assert(runs[5].s=="Left" and not runs[5].style.color,"restored")
local lines=rich.layout("<#69e1c2>Hair</color>\n<size=120%>髪型</size>_SoftwaveLongName",84,2,true)
assert(#lines==2,"lines")
for _,line in ipairs(lines) do assert(line.width<=84,"width") end
local d=0
rich.paint({drawText=function() d=d+1 end,drawRect=function() end},lines,80,80,1,1,1)
assert(d>=2,"paint")
return "rich spans, colors, bold, size, underline, wrapping and fit"
