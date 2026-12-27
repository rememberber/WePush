package com.fangxuele.tool.push.logic.carriersms;

import com.fangxuele.tool.push.bean.account.CarrierSmsAccountConfig;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

/** Real SDK and Netty login handshake, exclusively to a loopback fixture which closes immediately. No submit/send calls. */
public class CarrierSmsDependencySmokeTest {
    @Rule public TemporaryFolder temporary=new TemporaryFolder();
    @Test public void nativeSdkLinkageWithLoopbackLoginOnly()throws Exception{
        Path home=temporary.newFolder().toPath(),log=home.resolve("carrier-smoke.log");String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        Process child=new ProcessBuilder(java,"-Djava.awt.headless=true","-Duser.home="+home,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),CarrierSmsDependencySmokeTest.class.getName()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if(!child.waitFor(30,TimeUnit.SECONDS)){child.destroyForcibly();fail("Carrier fixture timed out: "+Files.readString(log));}
        assertEquals(Files.readString(log),0,child.exitValue());assertTrue(Files.readString(log).contains("CARRIER_LOCAL_LOGIN_OK"));
    }
    public static void main(String[] args){
        try{
            for(CarrierSmsProtocol protocol:CarrierSmsProtocol.values()){
                try(ServerSocket fixture=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
                    fixture.setSoTimeout(5000);var login=new CompletableFuture<Integer>();Thread.ofVirtual().start(()->{try(Socket peer=fixture.accept()){peer.setSoTimeout(3000);login.complete(peer.getInputStream().read());}catch(Exception e){login.completeExceptionally(e);}});
                    CarrierSmsAccountConfig c=new CarrierSmsAccountConfig();c.setProtocol(protocol);c.setHost("127.0.0.1");c.setPort(fixture.getLocalPort());c.setUsername("123456");c.setPassword("fixture");c.setSourceAddress("10690000");c.setMsgSrc("123456");c.setServiceId("svc");c.setCorpId("corp");c.setNodeId(123);c.setRequestTimeoutMillis(1500);
                    try(var client=new SmsClientCarrierGatewayClient(protocol.ordinal()+900,c)){
                        try{client.connect(2500);throw new AssertionError("Fixture never authenticates: "+protocol);}catch(Exception expected){/* fixture intentionally refuses login */}
                        if(login.get(5,TimeUnit.SECONDS)<0)throw new AssertionError("No protocol login bytes: "+protocol);
                    }
                    System.out.println("Loopback login attempted without submission: "+protocol);
                }
            }
            System.out.println("CARRIER_LOCAL_LOGIN_OK");System.exit(0);
        }catch(Throwable failure){failure.printStackTrace();System.exit(1);}
    }
}
