package com.fangxuele.tool.push.logic.msgsender;

import com.fangxuele.tool.push.bean.account.EmailAccountConfig;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** Jakarta Mail / Eclipse Angus adapter for Classic's existing SMTP configuration. */
final class ClassicMailTransport {
    record Account(String host, int port, String from, String user, String password, boolean ssl, boolean startTls) {
        @Override public String toString(){return "SMTP account (credentials redacted)";}
    }
    private ClassicMailTransport() {}
    static Account account(EmailAccountConfig c){return new Account(c.getMailHost(),Integer.parseInt(c.getMailPort()),c.getMailFrom(),c.getMailUser(),c.getMailPassword(),c.isMailSSL(),c.isMailStartTLS());}
    static Properties properties(Account a){
        Properties p=new Properties();p.setProperty("mail.smtp.host",a.host());p.setProperty("mail.smtp.port",Integer.toString(a.port()));p.setProperty("mail.smtp.auth","true");
        p.setProperty("mail.smtp.ssl.enable",Boolean.toString(a.ssl()));p.setProperty("mail.smtp.ssl.checkserveridentity","true");
        // Implicit TLS and STARTTLS are alternatives; explicitly requested STARTTLS must not downgrade.
        p.setProperty("mail.smtp.starttls.enable",Boolean.toString(a.startTls()&&!a.ssl()));p.setProperty("mail.smtp.starttls.required",Boolean.toString(a.startTls()&&!a.ssl()));
        p.setProperty("mail.smtp.connectiontimeout","15000");p.setProperty("mail.smtp.timeout","30000");p.setProperty("mail.smtp.writetimeout","30000");return p;
    }
    static MimeMessage message(Account account,List<String> to,List<String> cc,String title,String html,File[] attachments)throws MessagingException,IOException{
        Session session=Session.getInstance(properties(account));MimeMessage msg=new MimeMessage(session);msg.setFrom(new InternetAddress(account.from(),true));
        msg.setRecipients(Message.RecipientType.TO,addresses(to));if(cc!=null&&!cc.isEmpty())msg.setRecipients(Message.RecipientType.CC,addresses(cc));msg.setSubject(title,"UTF-8");
        if(attachments==null||attachments.length==0)msg.setContent(html,"text/html; charset=UTF-8");
        else{MimeMultipart body=new MimeMultipart("mixed");MimeBodyPart content=new MimeBodyPart();content.setContent(html,"text/html; charset=UTF-8");body.addBodyPart(content);for(File file:attachments){MimeBodyPart part=new MimeBodyPart();part.attachFile(file);body.addBodyPart(part);}msg.setContent(body);}
        msg.saveChanges();return msg;
    }
    static InternetAddress[] addresses(List<String> values)throws MessagingException{
        List<InternetAddress> list=new ArrayList<>();if(values!=null)for(String raw:values){if(raw==null||raw.isBlank())continue;InternetAddress[] parsed;
            try{parsed=InternetAddress.parse(raw,true);}catch(jakarta.mail.internet.AddressException e){parsed=InternetAddress.parse(raw.replace(';',','),true);}for(var addr:parsed){addr.validate();list.add(addr);}}
        if(list.isEmpty())throw new MessagingException("邮件收件人为空");return list.toArray(InternetAddress[]::new);
    }
    static void send(Account a,List<String> to,List<String> cc,String title,String html,File[] attachments)throws MessagingException,IOException{
        MimeMessage msg=message(a,to,cc,title,html,attachments);String user=a.user()==null||a.user().isBlank()?new InternetAddress(a.from()).getAddress():a.user();Transport.send(msg,user,a.password());
    }
}
