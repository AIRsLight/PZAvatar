PZARich = {}
local rich = PZARich
local colors = {white="ffffff",black="000000",red="ff4141",green="51e878",blue="4486ff",
    yellow="ffea53",cyan="52e5f4",aqua="52e5f4",orange="ffa540",purple="bc8bff",magenta="ff6ddd",
    pink="ff9dbc",lime="adff57",teal="3cdbca",grey="adaeb0",gray="adaeb0",silver="c0c0c0"}
local function parseColor(value)
    local hex = colors[value] or string.gsub(value,"^#","")
    if string.find(hex,"[^0-9a-f]") then return end
    if #hex == 3 or #hex == 4 then hex=string.gsub(hex,"(.)","%1%1") end
    if #hex ~= 6 and #hex ~= 8 then return end
    return {tonumber(string.sub(hex,1,2),16)/255,tonumber(string.sub(hex,3,4),16)/255,
        tonumber(string.sub(hex,5,6),16)/255,#hex==8 and tonumber(string.sub(hex,7,8),16)/255 or 1}
end

function rich.parse(text)
    local result,stack,style = {},{},{size=1}
    text = string.gsub(string.sub(text or "",1,1024),"\r","")
    text = string.gsub(text,"\n","<br>")
    local function append(s)
        if s=="" then return end
        s=string.gsub(s,"&lt;","<")
        s=string.gsub(s,"&gt;",">")
        s=string.gsub(s,"&amp;","&")
        result[#result+1]={s=s,style=style}
    end
    local pos=1
    while pos<=#text and #result<96 do
        local a,b,tag=string.find(text,"<([^<>]+)>",pos)
        if not a then append(string.sub(text,pos)) break end
        append(string.sub(text,pos,a-1))
        pos=b+1
        local raw=string.lower(tag)
        local key,arg=string.match(raw,"^([%a/]+)%s*=?%s*(.-)%s*$")
        if string.sub(raw,1,1)=="#" then key="color" arg=raw end
        arg=string.gsub(arg or "","[\"']","")
        if key=="br" or key=="br/" then
            result[#result+1]={newline=true}
        elseif key and string.sub(key,1,1)=="/" then
            for j=#stack,1,-1 do
                if stack[j].tag==string.sub(key,2) then
                    style=stack[j].style
                    for k=#stack,j,-1 do stack[k]=nil end
                    break
                end
            end
        elseif #stack<16 and (key=="b" or key=="u" or key=="s" or key=="color" or key=="size" or key=="alpha") then
            stack[#stack+1]={tag=key,style=style}
            local nextStyle={}
            for k,v in pairs(style) do nextStyle[k]=v end
            style=nextStyle
            if key=="color" then style.color=parseColor(arg) or style.color
            elseif key=="alpha" then
                local v=tonumber(string.gsub(arg,"^#",""),16)
                if v then style.alpha=math.max(0,math.min(1,v/255)) end
            elseif key=="size" then
                local v=tonumber((string.match(arg,"^[%d.]+")))
                if v then
                    if string.find(arg,"%%") then v=v/100
                    elseif not string.find(arg,"em") then v=v/16 end
                    style.size=math.max(.7,math.min(1.6,v))
                end
            else style[key]=true end
        elseif not key then append(string.sub(text,a,b)) end
    end
    return result
end

function rich.layout(text,width,maxLines,medium)
    local tm=getTextManager()
    local out={height=0}
    local line
    local function nextLine()
        if #out>=maxLines then return false end
        line={width=0,height=tm:getFontHeight(UIFont.Small)}
        out[#out+1]=line
        return true
    end
    local function add(s,style,font,w)
        line[#line+1]={s=s,style=style,font=font,x=line.width,w=w}
        line.width=line.width+w
        line.height=math.max(line.height,tm:getFontHeight(font))
    end
    nextLine()
    local done=false
    for _,run in ipairs(rich.parse(text)) do
        if done then break end
        if run.newline then
            if not nextLine() then break end
        else
            local st=run.style
            local font=UIFont.Small
            if st.size>=1.4 and medium then font=UIFont.Large
            elseif st.size>1.08 or (medium and st.size>.85) then font=UIFont.Medium end
            local s=run.s
            local function measure(t) return tm:MeasureStringX(font,t)+(st.b and 1 or 0) end
            while #s>0 do
                local free=width-line.width
                local w=measure(s)
                if w<=free then
                    add(s,st,font,w)
                    break
                end
                local last=#out==maxLines
                local suffix=last and "..." or ""
                local lo,hi=0,#s
                while lo<hi do
                    local mid=math.floor((lo+hi+1)*.5)
                    if measure(string.sub(s,1,mid)..suffix)<=free then lo=mid else hi=mid-1 end
                end
                if lo>0 or (last and measure(suffix)<=free) then
                    local p=string.sub(s,1,lo)..suffix
                    add(p,st,font,measure(p))
                end
                if last or not nextLine() then done=true break end
                s=string.sub(s,lo+1)
            end
        end
    end
    for _,row in ipairs(out) do out.height=out.height+row.height end
    return out
end

function rich.paint(panel,lines,cx,cy,r,g,b)
    local y=math.floor(cy-lines.height/2)
    for _,line in ipairs(lines) do
        for _,run in ipairs(line) do
            local st=run.style
            local col=st.color
            local red,green,blue=r,g,b
            if col then red,green,blue=col[1],col[2],col[3] end
            local alpha=math.max(.08,(st.alpha or 1)*(col and col[4] or 1))
            local x=math.floor(cx-line.width/2+run.x)
            local yy=y+math.floor((line.height-getTextManager():getFontHeight(run.font))/2)
            panel:drawText(run.s,x,yy,red,green,blue,alpha,run.font)
            if st.b then panel:drawText(run.s,x+1,yy,red,green,blue,alpha,run.font) end
            if st.u then panel:drawRect(x,y+line.height-1,run.w,1,alpha,red,green,blue) end
            if st.s then panel:drawRect(x,y+math.floor(line.height*.53),run.w,1,alpha,red,green,blue) end
        end
        y=y+line.height
    end
end
