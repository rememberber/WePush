package com.fangxuele.tool.push.logic.msgsender;

import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.dao.TMsgMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UpgradeUtil;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.net.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Real sender factory and fixture SQLite in child JVM; proxy is a dead loopback endpoint. */
public class OfflineDingDryRunTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void preparingAndDryRunningDingDoesNotAuthenticate() throws Exception {
        Path home=temporary.newFolder().toPath(), log=home.resolve("offline.log");
        String java=Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe":"java").toString();
        var process=new ProcessBuilder(java,"-Djava.awt.headless=true","-Duser.home="+home,
                "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                OfflineDingDryRunTest.class.getName()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();fail("offline dry run timed out");}
        assertEquals(Files.readString(log),0,process.exitValue());
        assertTrue(Files.readString(log).contains("OFFLINE_DING_OK"));
    }

    public static void main(String[] ignored) throws Exception {
        AtomicInteger networkLookups=new AtomicInteger();
        ProxySelector.setDefault(new ProxySelector() {
            @Override public List<Proxy> select(URI uri){
                networkLookups.incrementAndGet();
                return List.of(new Proxy(Proxy.Type.HTTP,new InetSocketAddress("127.0.0.1",1)));
            }
            @Override public void connectFailed(URI uri,SocketAddress address,java.io.IOException failure){}
        });
        UpgradeUtil.smoothUpgrade();
        TAccount account=new TAccount();
        account.setId(1);account.setMsgType(MessageTypeEnum.DING_CODE);account.setAccountName("offline test");
        account.setAccountConfig("{\"appKey\":\"synthetic\",\"appSecret\":\"synthetic\",\"agentId\":\"123\"}");
        MybatisUtil.getSqlSession().getMapper(TAccountMapper.class).insert(account);
        TMsg msg=new TMsg();
        msg.setId(1);msg.setAccountId(1);msg.setMsgType(MessageTypeEnum.DING_CODE);msg.setMsgName("offline");
        msg.setContent("{\"radioType\":\"work\",\"dingMsgType\":\"文本消息\",\"content\":\"offline $NICK_NAME\"}");
        MybatisUtil.getSqlSession().getMapper(TMsgMapper.class).insert(msg);
        IMsgSender sender=MsgSenderFactory.getMsgSender(1,1);
        SendResult result=sender.send(new String[]{"synthetic-user"});
        if(result.getOutcome()!=SendResult.Outcome.SIMULATED||networkLookups.get()!=0)
            throw new AssertionError("unexpected remote lookup or failed simulation "+result);
        System.out.println("OFFLINE_DING_OK");
    }
}
