package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fangxuele.wepush.next.service.application.ApplicationProblem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClassicMigrationIntegrationTest {
    private static final Path ROOT=Path.of(System.getProperty("java.io.tmpdir"),"wepush-next-classic-migration-"+UUID.randomUUID());
    private static final String TOKEN="classic-migration-test-bootstrap-token-at-least-32-chars";
    private static final String BASE="/api/v1/workspaces/ws_default";
    private static final String PREFIX=BASE+"/classic-migration";
    private static final String SECRET="synthetic-password-only-never-send";
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path temp;
    final HttpClient http=HttpClient.newHttpClient();
    final ObjectMapper json=new ObjectMapper();
    @DynamicPropertySource static void props(DynamicPropertyRegistry registry) {
        registry.add("wepush.database.path",()->ROOT.resolve("service.db").toString());
        registry.add("wepush.secret.master-key-path",()->ROOT.resolve("master-key.json").toString());
        registry.add("wepush.artifact.root",()->ROOT.resolve("artifacts").toString());
        registry.add("wepush.agent.identity.ca-key-path",()->ROOT.resolve("ca-key.pem").toString());
        registry.add("wepush.agent.identity.ca-certificate-path",()->ROOT.resolve("ca.pem").toString());
        registry.add("wepush.agent.grpc.port",()->"0");
        registry.add("wepush.security.enabled",()->"true");
        registry.add("wepush.security.bootstrap-token",()->TOKEN);
        registry.add("server.shutdown",()->"immediate");
    }

    @Test void previewsThenAtomicallyImportsAndNeverWritesSourceOrSends() throws Exception {
        Path fixture=temp.resolve("WePush.db");
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+fixture)) {
            try(var s=c.createStatement()) {
                s.execute("CREATE TABLE t_account(id INTEGER PRIMARY KEY,msg_type INTEGER,account_name TEXT,account_config TEXT)");
                s.execute("CREATE TABLE t_msg(id INTEGER PRIMARY KEY,msg_type INTEGER,account_id INTEGER,msg_name TEXT,content TEXT)");
                s.execute("CREATE TABLE t_people(id INTEGER PRIMARY KEY,msg_type INTEGER,account_id INTEGER,people_name TEXT)");
                s.execute("CREATE TABLE t_task(id INTEGER PRIMARY KEY,msg_type INTEGER,account_id INTEGER,title TEXT,message_id INTEGER,people_id INTEGER,task_mode INTEGER,task_period INTEGER,period_type INTEGER,cron TEXT,reimport_people INTEGER,result_alert INTEGER,interval_push INTEGER)");
                s.execute("INSERT INTO t_task VALUES(1,11,1,'每日邮件',1,1,1,2,2,'0 30 9 * * ?',0,0,0)");
                s.execute("CREATE TABLE t_people_data(id INTEGER PRIMARY KEY,people_id INTEGER,pin TEXT,var_data TEXT)");
                s.execute("INSERT INTO t_people VALUES(1,11,1,'邮箱名单'),(2,5,2,'短信名单')");
                s.execute("INSERT INTO t_people_data VALUES(1,1,'alice@example.invalid','[\"alice@example.invalid\",\"Alice\"]'),(2,2,'13000000000','[\"13000000000\",\"Bob\"]')");
            }
            try(var i=c.prepareStatement("INSERT INTO t_account VALUES(?,?,?,?)")) {
                account(i,1,11,"邮件账号","{\"mailHost\":\"smtp.example.invalid\",\"mailPort\":\"587\",\"mailFrom\":\"from@example.invalid\",\"mailUser\":\"dummy\",\"mailPassword\":\""+SECRET+"\",\"mailStartTLS\":true,\"mailSSL\":false}");
                account(i,2,5,"短信账号","{\"accessKeyId\":\"test-ak\",\"accessKeySecret\":\"test-sk\",\"sign\":\"test-sign\"}");
                account(i,3,7,"腾讯云账号","{\"secret\":\"not-supported\"}");
                account(i,4,25,"飞书账号","{\"webhook\":\"https://open.feishu.cn/open-apis/bot/v2/hook/test\",\"secret\":\"test-feishu-secret\"}");
                account(i,5,20,"腾讯云3.0","{\"secretId\":\"test-ak\",\"secretKey\":\"test-sk\",\"sdkAppId\":\"12345\",\"region\":\"ap-guangzhou\",\"endPoint\":\"sms.tencentcloudapi.com\",\"sign\":\"test-sign\"}");
                account(i,6,10,"华为云","{\"appKey\":\"test-ak\",\"appSecret\":\"test-sk\",\"accessUrl\":\"https://smsapi.cn-north-4.myhuaweicloud.com/sms/batchSendSms/v1\",\"senderCode\":\"12345\"}");
                account(i,7,23,"极光短信","{\"appKey\":\"test-ak\",\"masterSecret\":\"test-sk\"}");
                account(i,8,24,"极光推送","{\"appKey\":\"test-ak\",\"masterSecret\":\"test-sk\"}");
            }
            try(var i=c.prepareStatement("INSERT INTO t_msg VALUES(?,?,?,?,?)")) {
                message(i,1,11,1,"欢迎邮件","{\"title\":\"Hello $var1\",\"content\":\"<p>Welcome ${var1}!</p>\",\"files\":\"\",\"cc\":\"\"}");
                message(i,2,5,2,"短信模板","{\"templateId\":\"SMS_100\",\"templateDataList\":[{\"name\":\"name\",\"value\":\"$var1\"}]}");
                message(i,3,11,1,"复杂邮件","{\"title\":\"Hello\",\"content\":\"#if($var0)xxx#end\"}");
                message(i,4,25,4,"飞书通知","{\"title\":\"\",\"content\":\"Hello $var1\",\"feishuMsgType\":\"文本消息\",\"mentionType\":\"不@任何人\"}");
                message(i,5,20,5,"腾讯模板","{\"templateId\":\"1234\",\"templateDataList\":[{\"name\":\"1\",\"value\":\"$var1\"},{\"name\":\"2\",\"value\":\"$var2\"}]}");
                message(i,6,10,6,"华为模板","{\"templateId\":\"1234\",\"templateDataList\":[{\"name\":\"1\",\"value\":\"$var1\"}]}");
                message(i,7,23,7,"极光模板","{\"templateId\":\"1234\",\"templateDataList\":[{\"name\":\"name\",\"value\":\"$var1\"}]}");
                message(i,8,24,8,"推送","{\"audienceType\":\"registration_id\",\"content\":\"Hello $var1\",\"apnsProduction\":false}");
            }
        }
        byte[] bytes=Files.readAllBytes(fixture);String original=sha(bytes);
        assertEquals(401,upload(PREFIX+"/preview",bytes,null).statusCode());
        JsonNode operator=json.readTree(http.send(HttpRequest.newBuilder(uri(BASE+"/api-tokens"))
                .header("Authorization","Bearer "+TOKEN).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"migration-operator\",\"role\":\"OPERATOR\",\"ttl\":\"P1D\"}")).build(),HttpResponse.BodyHandlers.ofString()).body());
        assertEquals(403,upload(PREFIX+"/preview",bytes,operator.path("token").asText()).statusCode());
        assertEquals(400,upload(PREFIX+"/preview","not SQLite".getBytes(),TOKEN).statusCode());
        assertEquals(17,json.readTree(upload(PREFIX+"/preview",bytes,TOKEN).body()).path("readyCount").asInt());
        HttpResponse<String> response=upload(PREFIX+"/preview?scheduleTimezone=Asia%2FShanghai",bytes,TOKEN);
        assertEquals(200,response.statusCode(),response.body());assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(response.body().contains(SECRET));assertFalse(response.body().contains("alice@example.invalid"));assertFalse(response.body().contains("test-feishu-secret"));
        JsonNode preview=json.readTree(response.body());
        assertEquals(original,preview.path("sha256").asText());
        assertEquals(18,preview.path("readyCount").asInt(),response.body());
        assertEquals(2,preview.path("skippedCount").asInt());
        assertEquals(0,count("account_definition"));assertEquals(0,count("secret_record"));
        String commit=PREFIX+"/commit?scheduleTimezone=Asia%2FShanghai&fingerprint="+preview.path("fingerprint").asText();
        assertEquals(400,upload(commit,bytes,TOKEN).statusCode());
        assertEquals(409,upload(commit.replace("Asia%2FShanghai","UTC")+"&backupConfirmed=true",bytes,TOKEN).statusCode());
        assertEquals(409,upload(PREFIX+"/commit?fingerprint="+"0".repeat(64)+"&backupConfirmed=true",bytes,TOKEN).statusCode());
        // Inject a database failure after accounts and their encrypted credentials would have been written.
        jdbc.execute("CREATE TRIGGER migration_test_abort BEFORE INSERT ON message_definition BEGIN SELECT RAISE(ABORT, 'synthetic insert failure'); END");
        try {
            HttpResponse<String> rollback=upload(commit+"&backupConfirmed=true",bytes,TOKEN);
            assertEquals(409,rollback.statusCode(),rollback.body());assertTrue(rollback.body().contains("CLASSIC_IMPORT_ROLLED_BACK"));
            assertEquals(0,count("account_definition"));assertEquals(0,count("message_definition"));assertEquals(0,count("audience_definition"));assertEquals(0,count("secret_record"));
        } finally {jdbc.execute("DROP TRIGGER migration_test_abort");}
        jdbc.execute("CREATE TRIGGER migration_schedule_abort BEFORE INSERT ON schedule_definition BEGIN SELECT RAISE(ABORT, 'synthetic schedule insert failure'); END");
        try {
            assertEquals(409,upload(commit+"&backupConfirmed=true",bytes,TOKEN).statusCode());
            assertEquals(0,count("job_definition"));assertEquals(0,count("schedule_definition"));assertEquals(0,count("secret_record"));
        } finally {jdbc.execute("DROP TRIGGER migration_schedule_abort");}
        HttpResponse<String> imported=upload(commit+"&backupConfirmed=true",bytes,TOKEN);
        assertEquals(200,imported.statusCode(),imported.body());
        assertEquals(18,json.readTree(imported.body()).path("imported").asInt());
        assertEquals(7,count("account_definition"));assertEquals(7,count("message_definition"));assertEquals(2,count("audience_definition"));
        assertEquals(8,count("secret_record"));assertEquals(1,count("job_definition"));assertEquals(1,count("schedule_definition"));assertEquals(0,count("run_instance"));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM job_definition WHERE enabled = false",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM schedule_definition WHERE enabled = false AND timezone = 'Asia/Shanghai'",Integer.class));
        assertEquals(7,jdbc.queryForObject("SELECT count(*) FROM account_definition WHERE status = 'DISABLED'",Integer.class));
        String accountConfigs=jdbc.queryForList("SELECT * FROM account_definition").toString();
        assertTrue(accountConfigs.contains("classic-migration"));assertFalse(accountConfigs.contains(SECRET));
        assertTrue(jdbc.queryForList("SELECT * FROM message_revision").toString().contains("{{var1}}"));
        String recipientFields=jdbc.queryForList("SELECT * FROM audience_recipient").toString();
        assertTrue(recipientFields.contains("alice@example.invalid"));assertTrue(recipientFields.contains("var1"));
        JsonNode repeated=json.readTree(upload(PREFIX+"/preview?scheduleTimezone=Asia%2FShanghai",bytes,TOKEN).body());
        assertEquals(0,repeated.path("readyCount").asInt());assertEquals(18,repeated.path("duplicateCount").asInt());
        assertEquals(409,upload(commit+"&backupConfirmed=true",bytes,TOKEN).statusCode());
        assertEquals(original,sha(Files.readAllBytes(fixture)),"Original Classic file unchanged");
    }

    @Test void readerRejectsOversizeAndNonTableSchema() throws Exception {
        assertThrows(ApplicationProblem.class,()->ClassicMigrationReader.read(InputStream.nullInputStream(),ClassicMigrationReader.MAX_BYTES+1));
        Path fixture=temp.resolve("view.db");
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+fixture);var s=c.createStatement()) {
            s.execute("CREATE VIEW t_account AS SELECT 1 AS id");s.execute("CREATE TABLE t_msg(id INTEGER)");s.execute("CREATE TABLE t_people(id INTEGER)");s.execute("CREATE TABLE t_people_data(id INTEGER)");
        }
        byte[] content=Files.readAllBytes(fixture);
        var failure=assertThrows(ApplicationProblem.class,()->ClassicMigrationReader.read(new ByteArrayInputStream(content),content.length));
        assertEquals("CLASSIC_SCHEMA_UNSUPPORTED",failure.code());
    }
    static void account(java.sql.PreparedStatement i,int id,int type,String name,String config) throws Exception {
        i.setInt(1,id);i.setInt(2,type);i.setString(3,name);i.setString(4,config);i.executeUpdate();
    }
    static void message(java.sql.PreparedStatement i,int id,int type,int account,String name,String content) throws Exception {
        i.setInt(1,id);i.setInt(2,type);i.setInt(3,account);i.setString(4,name);i.setString(5,content);i.executeUpdate();
    }
    int count(String fixedTable) {return jdbc.queryForObject("SELECT count(*) FROM "+fixedTable,Integer.class);}
    URI uri(String path) {return URI.create("http://127.0.0.1:"+port+path);}
    HttpResponse<String> upload(String path,byte[] content,String token) throws Exception {
        var request=HttpRequest.newBuilder(uri(path)).header("Content-Type","application/octet-stream");
        if(token!=null)request.header("Authorization","Bearer "+token);
        return http.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(content)).build(),HttpResponse.BodyHandlers.ofString());
    }
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
}
