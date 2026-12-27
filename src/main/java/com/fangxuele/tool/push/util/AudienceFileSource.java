package com.fangxuele.tool.push.util;

import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import java.io.*;
import java.nio.charset.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;

/** Shared parser for CSV/TSV, legacy pipe TXT, and Excel first-sheet imports. */
public final class AudienceFileSource {
    private AudienceFileSource() {}
    public record Options(boolean header, String recipientColumn, String encoding) {}
    public static Options legacy(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        return new Options(name.endsWith(".xlsx") || name.endsWith(".xls"), "1", "自动");
    }
    public static void read(File file, Options options, Consumer<String[]> output) throws Exception {
        if (!file.isFile()) throw AudienceImportReport.invalid(-1,"文件","导入文件不存在或不是普通文件");
        String name=file.getName().toLowerCase(Locale.ROOT);
        Columns columns=new Columns(options,output);
        if(name.endsWith(".xlsx")||name.endsWith(".xls")){
            ClassicExcelReader.readFirstSheet(file,(sheet,index,line)-> {
                if(line==null||line.isEmpty())return;
                columns.accept(line.stream().map(v->v==null?"":v.toString()).toArray(String[]::new));
            });
        } else if(name.endsWith(".csv")||name.endsWith(".tsv")||name.endsWith(".txt")){
            Charset charset="自动".equals(options.encoding()) ? FileCharSetUtil.getCharSet(file) : Charset.forName(options.encoding());
            CharsetDecoder decoder=charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            try(Reader r=new InputStreamReader(Files.newInputStream(file.toPath()),decoder)){
                if(name.endsWith(".txt")){
                    try(BufferedReader br=new BufferedReader(r)){
                        String line;
                        while((line=br.readLine())!=null)columns.accept(line.split("\\|",-1));
                    }
                }else readDelimited(r,name.endsWith(".tsv")?'\t':',',columns);
            }
        } else throw AudienceImportReport.invalid(-1,"文件格式","不支持的导入文件格式");
    }
    public static void readPaste(String text, Options options, char separator, Consumer<String[]> output) throws Exception {
        if(text.length()>8*1024*1024)throw new IllegalArgumentException("粘贴内容过大，请保存为文件导入");
        readDelimited(new StringReader(text),separator,new Columns(options,output));
    }
    private static void readDelimited(Reader r,char sep,Columns columns)throws Exception{
        try(CSVReader reader=new CSVReaderBuilder(r).withCSVParser(new CSVParserBuilder().withSeparator(sep).build()).build()){
            String[] row;
            try{while((row=reader.readNext())!=null)columns.accept(row);}
            catch(com.opencsv.exceptions.CsvMalformedLineException ex){throw AudienceImportReport.invalid(columns.rowNumber+1,"CSV/TSV 格式","引号或记录结构错误");}
            catch(com.opencsv.exceptions.CsvValidationException ex){throw AudienceImportReport.invalid(columns.rowNumber+1,"CSV/TSV 格式","记录格式校验失败");}
        }
    }
    private static final class Columns implements Consumer<String[]> {
        private final Options options;
        private final Consumer<String[]> output;
        private int index=-1,rowNumber=0,expected=-1;
        private Columns(Options options,Consumer<String[]> output){this.options=options;this.output=output;}
        @Override public void accept(String[] row){
            rowNumber++;
            if(row.length==0)return;
            if(rowNumber==1&&row[0]!=null)row[0]=row[0].replaceFirst("^\\uFEFF","");
            if(rowNumber==1){
                if(options.header()) {
                    expected=row.length;
                    Set<String> names=new HashSet<>();
                    for(String name:row)if(name!=null&&!name.isBlank()&&!names.add(name.trim()))throw AudienceImportReport.invalid(rowNumber,"表头","存在重复字段名");
                    try{index=Integer.parseInt(options.recipientColumn().trim())-1;}
                    catch(NumberFormatException e){
                        for(int i=0;i<row.length;i++)if(Objects.equals(row[i].trim(),options.recipientColumn().trim())){index=i;break;}
                    }
                    if(index<0||index>=expected)throw AudienceImportReport.invalid(rowNumber,"表头","未找到指定的接收人字段");
                    return;
                }
                try{index=Integer.parseInt(options.recipientColumn().trim())-1;}
                catch(NumberFormatException e){throw AudienceImportReport.invalid(rowNumber,"接收人映射","无表头时需填写从 1 开始的列号");}
                expected=row.length;
            }
            if(Arrays.stream(row).allMatch(v->v==null||v.isBlank()))return;
            if(row.length!=expected||index<0||index>=row.length)
                throw AudienceImportReport.invalid(rowNumber,"列数/映射","列数不一致或缺少映射字段");
            if(row[index]==null||row[index].trim().isEmpty())throw AudienceImportReport.invalid(rowNumber,"接收人","接收人为空");
            String[] mapped=new String[row.length];
            mapped[0]=row[index].trim();int next=1;
            for(int i=0;i<row.length;i++)if(i!=index)mapped[next++]=row[i]==null?"":row[i];
            try{output.accept(mapped);}catch(RuntimeException failure){throw AudienceImportReport.sourceRow(failure,rowNumber);}
        }
    }
}
