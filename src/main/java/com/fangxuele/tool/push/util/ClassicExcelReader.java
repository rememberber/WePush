package com.fangxuele.tool.push.util;

import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.sax.handler.RowHandler;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.xml.sax.InputSource;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

/** First worksheet streaming reader. POI 6's native event API avoids Hutool's older OOXML SAX parser. */
public final class ClassicExcelReader {
    private ClassicExcelReader() {}
    public static void readFirstSheet(File file, RowHandler handler) throws Exception {
        if(file.getName().toLowerCase(Locale.ROOT).endsWith(".xls")){
            // The BIFF HSSF event reader remains compatible; keep streaming for legacy files.
            ExcelUtil.readBySax(file,0,handler);return;
        }
        try(OPCPackage pkg=OPCPackage.open(file,PackageAccess.READ)){
            XSSFReader reader=new XSSFReader(pkg);reader.setUseReadOnlySharedStringsTable(true);
            var sheets=reader.getSheetsData();if(!sheets.hasNext())throw new IllegalArgumentException("Excel 文件没有工作表");
            var rows=new XSSFSheetXMLHandler.SheetContentsHandler(){
                ArrayList<Object> cells;
                @Override public void startRow(int rowNum){cells=new ArrayList<>();}
                @Override public void endRow(int rowNum){handler.handle(0,rowNum,cells);}
                @Override public void cell(String reference,String formattedValue,Comment comment){
                    int column=reference==null?cells.size():new CellReference(reference).getCol();
                    if(column<0||column>=16384)throw new IllegalArgumentException("Excel 列超出范围");
                    while(cells.size()<=column)cells.add("");cells.set(column,formattedValue==null?"":formattedValue);
                }
            };
            try(InputStream sheet=sheets.next()){
                var parser=XMLHelper.newXMLReader();parser.setContentHandler(new XSSFSheetXMLHandler(reader.getStylesTable(),reader.getSharedStringsTable(),rows,new DataFormatter(Locale.getDefault()),false));parser.parse(new InputSource(sheet));
            }
        }
        handler.doAfterAllAnalysed();
    }
}
