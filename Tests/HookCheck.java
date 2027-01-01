import java.lang.reflect.*;
import java.lang.instrument.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.pool.TypePool;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.jar.asm.*;
import me.zed_0xff.zombie_buddy.Patch;

public class HookCheck {
    public static void main(String[] args)throws Exception{
        Method convert=Class.forName("me.zed_0xff.zombie_buddy.PatchTransformer").getDeclaredMethod("transformPatchClass",Class.class,Instrumentation.class,int.class,boolean.class);
        convert.setAccessible(true);
        AtomicReference<byte[]> generated=new AtomicReference<>();
        // A test recorder captures the converted advice bytes. No JVM classes are redefined.
        Instrumentation recorder=(Instrumentation)Proxy.newProxyInstance(HookCheck.class.getClassLoader(),new Class[]{Instrumentation.class},(obj,method,argv)->{
            if(!method.getName().equals("redefineClasses"))throw new AssertionError(method);
            generated.set(((ClassDefinition[])argv[0])[0].getDefinitionClassFile());
            return null;
        });
        int total=0;
        for(Class<?> root:new Class<?>[]{bridge.Main.class,pzaview.Main.class})for(Class<?> p:root.getDeclaredClasses()){
            Patch patch=p.getAnnotation(Patch.class);
            if(patch==null)continue;
            generated.set(null);
            convert.invoke(null,p,recorder,1,false);
            byte[] data=generated.get();
            if(data==null)throw new IllegalStateException("patch not converted "+p);
            var cl=new ClassFileLocator.Compound(ClassFileLocator.Simple.of(p.getName(),data),ClassFileLocator.ForClassLoader.ofSystemLoader());
            var pool=TypePool.Default.of(cl);
            var advice=pool.describe(p.getName()).resolve();
            var target=pool.describe(patch.className()).resolve();
            var result=new ByteBuddy().redefine(target,cl)
                .visit(Advice.to(advice,cl).on(ElementMatchers.named(patch.methodName()))).make().getBytes();
            List<String> calls=new ArrayList<>();
            new ClassReader(result).accept(new ClassVisitor(Opcodes.ASM9){
                public MethodVisitor visitMethod(int flags,String method,String desc,String sig,String[] exceptions){
                    if(!method.equals(patch.methodName()))return null;
                    return new MethodVisitor(Opcodes.ASM9){
                        public void visitMethodInsn(int op,String owner,String name,String desc,boolean iface){
                            if(owner.equals("pzaview/Main") || owner.equals("bridge/Main"))calls.add(name);
                        }
                    };
                }
            },0);
            if(calls.isEmpty())throw new AssertionError("no advice for "+patch.methodName());
            System.out.println("OK "+patch.methodName()+" "+calls);
            total++;
        }
        if(total!=10)throw new AssertionError(total);
    }
}
