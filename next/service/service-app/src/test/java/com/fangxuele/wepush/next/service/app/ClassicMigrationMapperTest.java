package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fangxuele.wepush.next.core.api.ConfigDocument;
import com.fangxuele.wepush.next.service.infrastructure.ServiceLoaderProviderRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClassicMigrationMapperTest {
    final ObjectMapper json=new ObjectMapper();
    final ClassicMigrationMapper mapper=new ClassicMigrationMapper(json);
    final ServiceLoaderProviderRegistry registry=new ServiceLoaderProviderRegistry(getClass().getClassLoader());
    @Test void convertsVerifiedClassicBeanShapesForEverySupportedCoreChannel() throws Exception {
        verify(1,"{\"appId\":\"test-app\",\"appSecret\":\"synthetic\"}","{\"templateId\":\"test-template\",\"url\":\"https://example.invalid\",\"templateDataList\":[{\"name\":\"name\",\"value\":\"$var1\"}]}","synthetic-openid");
        verify(3,"{\"appId\":\"test-app\",\"appSecret\":\"synthetic\"}","{\"kefuMsgType\":\"文本消息\",\"content\":\"hello $var1.\"}","synthetic-openid");
        verify(18,"{\"appId\":\"test-app\",\"appSecret\":\"synthetic\"}","{\"templateId\":\"test-template\",\"page\":\"pages/index/index\",\"templateDataList\":[{\"name\":\"thing1\",\"value\":\"$var1\"}]}","synthetic-openid");
        verify(19,"{\"appId\":\"test-app\",\"appSecret\":\"synthetic\"}","{\"templateId\":\"test-template\",\"url\":\"pages/index/index\",\"templateDataList\":[{\"name\":\"thing1\",\"value\":\"$var1\"}]}","synthetic-openid");
        verify(12,"{\"corpId\":\"corp\",\"agentId\":\"1000\",\"secret\":\"synthetic\"}","{\"cpMsgType\":\"文本消息\",\"content\":\"hello $var1\"}","synthetic-user");
        verify(14,"{}","{\"radioType\":\"robot\",\"webHook\":\"https://oapi.dingtalk.com/robot/send?access_token=synthetic\",\"dingMsgType\":\"文本消息\",\"content\":\"hello $var1\"}","13000000000");
        verify(27,"{\"accessKeyId\":\"test-ak\",\"accessKeySecret\":\"synthetic\",\"sign\":\"test-sign\",\"region\":\"cn-beijing-6\"}","{\"templateId\":\"test-template\",\"templateDataList\":[{\"name\":\"name\",\"value\":\"$var1\"}]}","13000000000");
    }
    private void verify(int type,String config,String content,String primary) throws Exception {
        var a=new ClassicMigrationReader.Row(10,type,0,"Account",config);
        var m=new ClassicMigrationReader.Row(11,type,10,"Message",content);
        var p=new ClassicMigrationReader.Row(12,type,10,"People","");
        var account=mapper.account(a,List.of(m));var message=mapper.message(m,a);
        var provider=registry.find(ClassicMigrationMapper.provider(type),ClassicMigrationMapper.VERSION).orElseThrow();
        assertTrue(provider.validateAccount(document(provider.descriptor().accountSchema(),account.value())).validResult(),"account type "+type);
        assertTrue(provider.validateMessage(document(provider.descriptor().messageSchema(),message.value())).validResult(),"message type "+type);
        assertFalse(json.writeValueAsString(account.value()).contains("synthetic"),"secrets replaced by refs");
        assertTrue(json.writeValueAsString(message.value()).contains("{{var1}}"));
        var recipients=mapper.audience(p,List.of(new ClassicMigrationReader.Recipient(15,"[\""+primary+"\",\"value\"]")));
        assertEquals("value",((Map<?,?>)recipients.getFirst().fields()).get("var1"));
        if(type==14)assertEquals("mobile",message.value().get("mentionField"));
    }
    private ConfigDocument document(ConfigDocument schema,Object value)throws Exception {
        return new ConfigDocument(schema.schemaId(),schema.schemaVersion(),schema.mediaType(),json.writeValueAsBytes(value));
    }
    @Test void neverEvaluatesVelocityOrSilentlyCopiesUnmappedAuthenticationSettings(){
        assertThrows(ClassicMigrationMapper.Skip.class,()->mapper.message(new ClassicMigrationReader.Row(1,11,0,"Test","{\"title\":\"hi\",\"content\":\"$var1.toUpperCase()\"}"),null));
        assertThrows(ClassicMigrationMapper.Skip.class,()->mapper.account(new ClassicMigrationReader.Row(2,1,0,"Test","{\"mpUseProxy\":true,\"appId\":\"a\",\"appSecret\":\"b\"}"),List.of()));
        assertThrows(ClassicMigrationMapper.Skip.class,()->mapper.message(new ClassicMigrationReader.Row(3,11,0,"Test","{\"title\":\"hi\",\"content\":\"test\",\"files\":\"/never/read\"}"),null));
        assertThrows(ClassicMigrationMapper.Skip.class,()->mapper.account(new ClassicMigrationReader.Row(4,25,0,"Test","{\"webhook\":\"https://example.invalid\"}"),List.of()));
    }
}
