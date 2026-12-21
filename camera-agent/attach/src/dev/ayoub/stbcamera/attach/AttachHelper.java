package dev.ayoub.stbcamera.attach;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;
import java.io.File;
/** Lists JVMs and loads the camera agent into an already-running Java process. */
public final class AttachHelper {
    private AttachHelper() { }
    public static void main(String[] args) {
        try {
            if(args.length==1 && "list".equalsIgnoreCase(args[0])){
                for(VirtualMachineDescriptor vm:VirtualMachine.list()){
                    String n=vm.displayName()==null?"":vm.displayName().replace('|','/').replace('\n',' ');
                    System.out.println(vm.id()+"|"+n);
                } return;
            }
            if(args.length==3 && "attach".equalsIgnoreCase(args[0])){
                File jar=new File(args[2]).getCanonicalFile();if(!jar.isFile())throw new IllegalArgumentException("Agent JAR not found: "+jar);
                VirtualMachine vm=null;
                try{vm=VirtualMachine.attach(args[1]);vm.loadAgent(jar.getAbsolutePath(),"port=47623");System.out.println("ATTACHED|"+args[1]);}
                finally{if(vm!=null)vm.detach();}
                return;
            }
            System.err.println("Usage: list | attach <pid> <agent.jar>");System.exit(2);
        }catch(Throwable ex){System.err.println("ATTACH_ERROR|"+ex.getClass().getName()+"|"+String.valueOf(ex.getMessage()).replace('|','/'));System.exit(1);}
    }
}
