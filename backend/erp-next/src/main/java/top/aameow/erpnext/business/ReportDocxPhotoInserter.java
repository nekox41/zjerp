package top.aameow.erpnext.business;

import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Replaces the existing sample-photo grids inside each system section.
 * It deliberately uses the template's own 2x2 photo tables instead of
 * appending an unrelated gallery at the end of the report.
 */
@Service
public class ReportDocxPhotoInserter {
    private static final List<String> SYSTEMS = List.of(
        "火灾自动报警系统", "消防给水系统", "消火栓系统", "自动喷水灭火系统",
        "防烟排烟系统", "消防应急照明和疏散指示系统", "防火分隔设施",
        "电气火灾监控系统", "消防电源监控系统", "火灾警报和消防应急广播系统",
        "消防专用电话系统", "消防电梯", "消防供配电设施", "建筑灭火器"
    );
    private static final Pattern PREFIX = Pattern.compile("^(?:[（(]\\s*[一二三四五六七八九十百]+\\s*[）)]|[一二三四五六七八九十百]+[、.．])\\s*");
    public record Photo(String system, byte[] bytes, String filename, String takenOn, String caption) { }
    private record Block(int headingIndex, int tableIndex, int noteIndex, XWPFTable table) { }

    public Set<String> supportedSystems() { return new LinkedHashSet<>(SYSTEMS); }

    public void insert(XWPFDocument document, List<Photo> photos) { insert(document,photos,true); }

    public void insert(XWPFDocument document, List<Photo> photos, boolean replaceExisting) {
        insert(document,photos,replaceExisting,supportedSystems());
    }
    public void insert(XWPFDocument document,List<Photo> photos,boolean replaceExisting,Set<String> systems){
        if(document==null||photos==null||systems==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"缺少报告、照片或系统分类");
        Map<Photo,ImageInfo> images=new IdentityHashMap<>();
        Map<String,List<Photo>> bySystem = new LinkedHashMap<>();
        for (Photo photo : photos) {
            if(photo==null||InspectionDocxBinder.invalidXml(photo.caption())||InspectionDocxBinder.invalidXml(photo.takenOn())||InspectionDocxBinder.invalidXml(photo.filename()))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"照片或照片文字无效");
            String system = normalize(photo.system(),systems);
            if (system == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"存在无效的消防系统分类");
            images.computeIfAbsent(photo,p->inspectImage(p.bytes()));
            bySystem.computeIfAbsent(system,k->new ArrayList<>()).add(photo);
        }

        List<IBodyElement> body = new ArrayList<>(document.getBodyElements());
        String activeSystem = null;
        Map<String,List<Block>> blocks = new LinkedHashMap<>();
        Map<String,Integer> sectionOrder = new LinkedHashMap<>();
        for (int i=0;i<body.size();i++) {
            IBodyElement element=body.get(i);
            if (element instanceof XWPFParagraph paragraph) {
                String text=paragraph.getText()==null?"":paragraph.getText().trim();
                String system=normalize(text,systems);
                if (system!=null) {
                    activeSystem=system;
                    sectionOrder.putIfAbsent(system,i);
                } else if ("现场检测照片".equals(text) && activeSystem!=null) {
                    int tableIndex=i+1;
                    int noteIndex=i+2;
                    if (tableIndex<body.size() && body.get(tableIndex) instanceof XWPFTable table
                        && !table.getRows().isEmpty()) {
                        validatePhotoGrid(table);
                        blocks.computeIfAbsent(activeSystem,k->new ArrayList<>())
                            .add(new Block(i,tableIndex,noteIndex,table));
                    }
                }
            }
        }

        // A category must exist as a real system heading in this template.
        for (String system : bySystem.keySet()) {
            if (!sectionOrder.containsKey(system))
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "所选 DOCX 模板中没有“"+system+"”章节，不能安全插入该分类照片");
            if (!blocks.containsKey(system) || blocks.get(system).isEmpty())
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "模板“"+system+"”章节没有可识别的现场照片表格，暂不能自动插入");
        }

        if(!replaceExisting) {
            for(Map.Entry<String,List<Photo>> entry:bySystem.entrySet()) {
                List<Block> found=blocks.get(entry.getKey());
                if(found==null||found.isEmpty())throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "模板“"+entry.getKey()+"”章节没有可识别的现场照片表格，暂不能自动插入");
                XWPFTable target=found.get(found.size()-1).table();
                List<Photo> assigned=entry.getValue();
                for(int i=0;i<assigned.size();) {
                    XWPFTableRow row=target.createRow();
                    ensureTwoCells(row);
                    fillCell(row.getCell(0),assigned.get(i++),images);
                    if(i<assigned.size())fillCell(row.getCell(1),assigned.get(i++),images);
                    else clearCell(row.getCell(1));
                }
            }
            return;
        }

        // Remove all unused photo groups first (descending indexes), then fill
        // the retained native tables. This avoids leaking template/sample photos.
        List<Integer> removals=new ArrayList<>();
        for (Map.Entry<String,List<Block>> entry : blocks.entrySet()) {
            List<Photo> assigned=bySystem.getOrDefault(entry.getKey(),List.of());
            List<Block> found=entry.getValue();
            int required=0,capacity=0;
            while(required<found.size()&&capacity<assigned.size())capacity+=found.get(required++).table().getRows().size()*2;
            for(int n=required;n<found.size();n++) {
                Block b=found.get(n);
                removals.add(b.headingIndex()); removals.add(b.tableIndex());
                if (b.noteIndex()<body.size() && body.get(b.noteIndex()) instanceof XWPFParagraph p
                    && p.getText().startsWith("注：应附彩色照片")) removals.add(b.noteIndex());
            }
        }
        removals.stream().distinct().sorted(Comparator.reverseOrder()).forEach(document::removeBodyElement);

        // Re-read the current body after removals and re-associate remaining
        // photo grids with the active system heading.
        body=new ArrayList<>(document.getBodyElements());
        activeSystem=null;
        Map<String,List<XWPFTable>> retained=new LinkedHashMap<>();
        for(int i=0;i<body.size();i++) {
            IBodyElement element=body.get(i);
            if(element instanceof XWPFParagraph p) {
                String text=p.getText()==null?"":p.getText().trim();
                String system=normalize(text,systems);
                if(system!=null) activeSystem=system;
                else if("现场检测照片".equals(text) && activeSystem!=null && i+1<body.size()
                    && body.get(i+1) instanceof XWPFTable table) {
                    retained.computeIfAbsent(activeSystem,k->new ArrayList<>()).add(table);
                }
            }
        }

        for(String system:sectionOrder.keySet()) {
            List<Photo> assigned=bySystem.getOrDefault(system,List.of());
            List<XWPFTable> tables=retained.getOrDefault(system,List.of());
            if(assigned.isEmpty()) continue;
            if(tables.isEmpty()) continue; // checked above
            int capacity=tables.stream().mapToInt(t->t.getRows().size()*2).sum();
            XWPFTable last=tables.get(tables.size()-1);
            while(assigned.size()>capacity) {
                XWPFTableRow row=last.createRow();
                ensureTwoCells(row);
                capacity+=2;
            }
            int index=0;
            for(XWPFTable table:tables) {
                for(XWPFTableRow row:table.getRows()) {
                    ensureTwoCells(row);
                    for(int col=0;col<2;col++) {
                        XWPFTableCell cell=row.getCell(col);
                        if(index<assigned.size()) fillCell(cell,assigned.get(index++),images);
                        else clearCell(cell);
                    }
                }
            }
            for(XWPFTableRow row:last.getRows()) {
                // no-op: capacity was established above; rows are filled in table order
            }
        }
    }

    private static void validatePhotoGrid(XWPFTable table){
        for(XWPFTableRow row:table.getRows()){
            if(row.getTableCells().size()!=2)throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"现场照片表必须是两列独立单元格");
            for(XWPFTableCell cell:row.getTableCells()){
                if(!cell.getTables().isEmpty()||unsafeGridNode(cell.getCTTc().getDomNode()))
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"现场照片表存在合并、嵌套或复杂对象，不能安全覆盖");
                String text=cell.getText();
                if(text!=null&&text.matches("(?s).*(签字|签章|盖章|印章|审核人|批准人|检测人).*"))
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"现场照片表含签署信息，不能自动覆盖");
            }
        }
    }
    private static boolean unsafeGridNode(org.w3c.dom.Node n){
        if(n.getNodeType()==org.w3c.dom.Node.ELEMENT_NODE&&Set.of("vMerge","hMerge","sdt","fldChar","fldSimple","object","hyperlink").contains(n.getLocalName()))return true;
        for(var child=n.getFirstChild();child!=null;child=child.getNextSibling())if(unsafeGridNode(child))return true;
        return false;
    }
    private static void ensureTwoCells(XWPFTableRow row) {
        row.setCantSplitRow(true);
        while(row.getTableCells().size()<2) row.addNewTableCell();
    }

    record ImageInfo(int width,int height,int type) { }

    static ImageInfo inspectImage(byte[] bytes) {
        if(bytes==null||bytes.length==0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"照片内容为空");
        try(var stream=new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))){
            var readers=javax.imageio.ImageIO.getImageReaders(stream);
            if(!readers.hasNext())throw new java.io.IOException();
            var reader=readers.next();
            try{
                reader.setInput(stream);
                int type=switch(reader.getFormatName().toUpperCase(Locale.ROOT)){
                    case "JPEG" -> Document.PICTURE_TYPE_JPEG;
                    case "PNG" -> Document.PICTURE_TYPE_PNG;
                    default -> throw new java.io.IOException();
                };
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<=0||h<=0||w>65535||h>65535||(long)w*h>60000000L)
                    throw new java.io.IOException("invalid image dimensions");
                reader.addIIOReadWarningListener((source,warning)->{throw new IllegalArgumentException(warning);});
                reader.read(0).flush();
                return new ImageInfo(w,h,type);
            }finally{reader.dispose();}
        }catch(java.io.IOException|RuntimeException ex){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请上传完整且尺寸有效的 JPG 或 PNG 照片",ex);
        }
    }

    private static void fillCell(XWPFTableCell cell,Photo photo,Map<Photo,ImageInfo> images) {
        clearCell(cell);
        cell.setVerticalAlignment(XWPFTableCell.XWPFVertAlign.CENTER);
        XWPFParagraph image=cell.getParagraphs().get(0);
        image.setAlignment(ParagraphAlignment.CENTER);image.setSpacingBefore(0);image.setSpacingAfter(0);
        try {
            ImageInfo info=images.get(photo);
            int imageWidth=info.width(),imageHeight=info.height(),type=info.type();
            double scale=Math.min((81.0/25.4*72)/imageWidth,(108.0/25.4*72)/imageHeight);
            int width=Math.max(1,(int)Math.round(imageWidth*scale));
            int height=Math.max(1,(int)Math.round(imageHeight*scale));
            image.createRun().addPicture(new ByteArrayInputStream(photo.bytes()),type,Objects.toString(photo.filename(),"photo"),Units.toEMU(width),Units.toEMU(height));
        } catch(Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"照片无法写入 DOCX："+photo.filename(),e);
        }
        String date=photo.takenOn()==null?"":photo.takenOn().replace("-",".");
        String label=(date+(photo.caption()==null||photo.caption().isBlank()?"":"  "+photo.caption())).trim();
        if(!label.isBlank()) {
            XWPFParagraph caption=cell.addParagraph();
            caption.setAlignment(ParagraphAlignment.CENTER);
            caption.setSpacingBefore(0);caption.setSpacingAfter(0);var run=caption.createRun();run.setFontSize(9);
            String[] lines=label.split("\\R",-1);for(int i=0;i<lines.length;i++){if(i>0)run.addBreak();run.setText(lines[i]);}
        }
    }

    private static void clearCell(XWPFTableCell cell) {
        while(!cell.getParagraphs().isEmpty()) cell.removeParagraph(0);
        cell.addParagraph();
    }

    private static String normalize(String text,Set<String> systems) {
        if(text==null) return null;
        if(systems.contains(text.trim()))return text.trim();
        String value=PREFIX.matcher(text.trim()).replaceFirst("").trim();
        if("消防应急照明及疏散指示系统".equals(value)
            || "应急照明和疏散指示系统".equals(value)
            || "应急照明及疏散指示系统".equals(value))
            value="消防应急照明和疏散指示系统";
        if("消防应急照明和疏散指示系统".equals(value))return systems.contains(value)?value:null;
        return systems.contains(value)?value:null;
    }
}
