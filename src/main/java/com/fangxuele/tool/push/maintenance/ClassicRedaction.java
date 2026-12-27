package com.fangxuele.tool.push.maintenance;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.pattern.ThrowableHandlingConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.regex.Pattern;

/** Redact common credential syntax and URLs. Arbitrary provider bodies and
 * unknown secrets must still never be logged; diagnostics do not export logs. */
public final class ClassicRedaction {
    private static final Pattern CREDENTIAL=Pattern.compile("(?i)([\\\"']?(?:password|passwd|pwd|secret|appsecret|appkey|api[-_]?key|access[-_]?key(?:id|secret)?|token|authorization|sign(?:ature)?|webhook|account_config)[\\\"']?\\s*[:=]\\s*)(?:\\\"[^\\\"\\r\\n]*\\\"|'[^'\\r\\n]*'|[^,;\\s}]+)");
    private static final Pattern URL=Pattern.compile("(?i)(?:https?|jdbc:[a-z0-9]+)://[^\\s<>\\\"']+");
    private static final Pattern BEARER=Pattern.compile("(?i)\\bBearer\\s+[^\\s,;]+");
    private ClassicRedaction(){}
    public static String mask(String text){
        if(text==null)return "";
        if(text.contains("\n\tat ")||text.contains("\r\n\tat "))return "[异常堆栈详情已隐藏]";
        String bounded=text.length()>16384?text.substring(0,16384)+" [截断]":text;
        return URL.matcher(CREDENTIAL.matcher(BEARER.matcher(bounded).replaceAll("Bearer [已隐藏]")).replaceAll("$1[已隐藏]")).replaceAll("[链接已隐藏]");
    }
    public static final class Message extends ClassicConverter{
        @Override public String convert(ILoggingEvent event){return mask(event.getFormattedMessage());}
    }
    public static final class ErrorType extends ThrowableHandlingConverter{
        @Override public String convert(ILoggingEvent event){
            if(event.getThrowableProxy()==null)return "";
            return "[异常类型："+event.getThrowableProxy().getClassName()+"，详情已隐藏]";
        }
    }
}
