package bridge;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.*;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
public final class LuaTest {
    public static void main(String[] args) throws Exception {
        var platform=J2SEPlatform.getInstance();
        var env=platform.newEnvironment();
        var thread=new KahluaThread(platform,env);
        for(String file:args){
            var path=Path.of(file);
            var script=Files.readString(path,StandardCharsets.UTF_8);
            var closure=LuaCompiler.loadstring(script,path.getFileName().toString(),env);
            Object[] output=thread.pcall(closure,new Object[0]);
            if(output.length==0 || !Boolean.TRUE.equals(output[0]))throw new AssertionError(file+" "+java.util.Arrays.toString(output));
            System.out.println("PASS: "+path.getFileName()+" "+(output.length>1?output[1]:""));
        }
    }
}
