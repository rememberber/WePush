package com.fangxuele.tool.push.util;
import org.junit.Test;
import java.nio.file.*;
import java.nio.charset.*;
import java.util.*;
import static org.junit.Assert.*;
public class AudienceFileSourceTest {
    @Test public void namedFieldAndQuotedCsv()throws Exception{
        List<String[]> rows=new ArrayList<>();
        AudienceFileSource.readPaste("name,pin,note\n\"Ada, B\",00042,\"line1\nline2\"",new AudienceFileSource.Options(true,"pin","UTF-8"),',',rows::add);
        assertArrayEquals(new String[]{"00042","Ada, B","line1\nline2"},rows.get(0));
    }
    @Test public void tsvEmptyColumnsAndInvalidRecipient()throws Exception{
        List<String[]> rows=new ArrayList<>();
        AudienceFileSource.readPaste("pin\tname\toptional\n001\t赵\t",new AudienceFileSource.Options(true,"pin","UTF-8"),'\t',rows::add);
        assertArrayEquals(new String[]{"001","赵",""},rows.get(0));
        assertThrows(IllegalArgumentException.class,()->AudienceFileSource.readPaste("pin\tname\n\tmissing",new AudienceFileSource.Options(true,"pin","UTF-8"),'\t',rows::add));
    }
    @Test public void bomAndGb18030()throws Exception{
        Path file=Files.createTempFile("audience-test-", ".csv");
        try{
            List<String[]> rows=new ArrayList<>();
            Files.writeString(file,"\uFEFFpin,name\n001,赵", StandardCharsets.UTF_8);
            AudienceFileSource.read(file.toFile(),new AudienceFileSource.Options(true,"pin","自动"),rows::add);
            assertArrayEquals(new String[]{"001","赵"},rows.get(0));
            rows.clear();Files.writeString(file,"pin,name\n002,钱",Charset.forName("GB18030"));
            AudienceFileSource.read(file.toFile(),new AudienceFileSource.Options(true,"pin","GB18030"),rows::add);
            assertArrayEquals(new String[]{"002","钱"},rows.get(0));
        }finally{Files.deleteIfExists(file);}
    }
}
