package com.fangxuele.tool.push.logic.msgsender;

import jakarta.mail.Message;
import jakarta.mail.internet.MimeMultipart;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class ClassicMailTransportTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    @Test public void preservesChineseHtmlCcAttachmentsAndSecuritySettings()throws Exception{
        var account=new ClassicMailTransport.Account("example.invalid",587,"发件人 <sender@example.invalid>","user","fixture-password",false,true);
        var props=ClassicMailTransport.properties(account);assertEquals("true",props.getProperty("mail.smtp.starttls.required"));assertEquals("true",props.getProperty("mail.smtp.ssl.checkserveridentity"));assertFalse(props.toString().contains("fixture-password"));
        var ssl=ClassicMailTransport.properties(new ClassicMailTransport.Account("example.invalid",465,"sender@example.invalid","user","fixture",true,true));assertEquals("true",ssl.getProperty("mail.smtp.ssl.enable"));assertEquals("false",ssl.getProperty("mail.smtp.starttls.enable"));
        File file=tmp.newFile("测试附件.txt");Files.writeString(file.toPath(),"附件内容");
        var msg=ClassicMailTransport.message(account,List.of("a@example.invalid"),List.of("b@example.invalid;c@example.invalid"),"测试标题","<p>测试内容</p>",new File[]{file});assertEquals("测试标题",msg.getSubject());assertEquals(1,msg.getRecipients(Message.RecipientType.TO).length);assertEquals(2,msg.getRecipients(Message.RecipientType.CC).length);MimeMultipart multipart=(MimeMultipart)msg.getContent();assertEquals(2,multipart.getCount());assertTrue(multipart.getBodyPart(0).getContent().toString().contains("测试内容"));assertEquals("测试附件.txt",multipart.getBodyPart(1).getFileName());
    }
    @Test public void sendsOnlyToAnIsolatedLoopbackSmtpFixture()throws Exception{
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
            server.setSoTimeout(8000);var received=new CompletableFuture<String>();Thread.ofVirtual().start(()->{
                try(Socket peer=server.accept();var in=new BufferedReader(new InputStreamReader(peer.getInputStream(),StandardCharsets.US_ASCII));var out=new PrintWriter(new OutputStreamWriter(peer.getOutputStream(),StandardCharsets.US_ASCII),true)){
                    peer.setSoTimeout(8000);var envelope=new StringBuilder();out.print("220 localhost fixture\r\n");out.flush();String line;
                    while((line=in.readLine())!=null){String upper=line.toUpperCase(java.util.Locale.ROOT);
                        if(upper.startsWith("EHLO")){out.print("250-localhost\r\n250 AUTH PLAIN\r\n");}
                        else if(upper.startsWith("AUTH PLAIN")){if(upper.equals("AUTH PLAIN")){out.print("334 \r\n");out.flush();in.readLine();}out.print("235 authenticated\r\n");}
                        else if(upper.equals("DATA")){out.print("354 go ahead\r\n");out.flush();while((line=in.readLine())!=null&&!line.equals("."))envelope.append(line).append('\n');out.print("250 accepted\r\n");}
                        else if(upper.equals("QUIT")){out.print("221 bye\r\n");out.flush();received.complete(envelope.toString());return;}
                        else{envelope.append(line).append('\n');out.print("250 ok\r\n");}out.flush();
                    }received.complete(envelope.toString());
                }catch(Exception e){received.completeExceptionally(e);}
            });
            var account=new ClassicMailTransport.Account("127.0.0.1",server.getLocalPort(),"sender@example.invalid","test","not-real",false,false);
            ClassicMailTransport.send(account,List.of("recipient@example.invalid"),List.of("cc@example.invalid"),"local test","<p>loopback-only</p>",null);String wire=received.get(10,TimeUnit.SECONDS);assertTrue(wire.contains("recipient@example.invalid"));assertTrue(wire.contains("cc@example.invalid"));assertTrue(wire.contains("loopback-only"));
        }
    }
}
