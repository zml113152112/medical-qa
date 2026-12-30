package com.medical.knowledge.impl;


import com.medical.knowledge.KnowledgeObjectStorage;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import com.medical.utils.HashUtil;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import com.medical.knowledge.KnowledgeFileService;

import jakarta.annotation.Resource;
/**
 * 知识文件服务：类型/大小/魔数/SHA-256 校验、对象存储与多格式正文抽取。
 * 对应需求 8 章「文件类型检查、文档解析、内容清洗」与错误码 3001/3002/3011/4010/3004。
 * 二进制落地由 {@link KnowledgeObjectStorage} 负责，支持 local 与 minio 两种后端。
 */
@Service
public class KnowledgeFileServiceImpl implements KnowledgeFileService {

    @Resource
    public KnowledgeProperties properties;
    @Resource
    public KnowledgeObjectStorage objectStorage;

    /** 校验并落地文件（同 hash 复用已有对象，不重复写入） */
    public StoredFile validateAndStore(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.FILE_TYPE_UNSUPPORTED, "上传文件不能为空");
        }
        String original = StringUtils.cleanPath(file.getOriginalFilename() == null ? "upload" : file.getOriginalFilename());
        int dot = original.lastIndexOf('.');
        String ext = dot < 0 ? "" : original.substring(dot + 1).toLowerCase(Locale.ROOT);
        List<String> allowed = properties.getUpload().getAllowedTypes();
        if (!allowed.contains(ext)) {
            throw new BusinessException(ResultCode.FILE_TYPE_UNSUPPORTED, "不支持的文件类型: " + ext);
        }
        if (file.getSize() > properties.getUpload().maxFileSizeBytes()) {
            throw new BusinessException(ResultCode.FILE_TOO_LARGE,
                    "文件超过 " + properties.getUpload().getMaxFileSize() + " 限制");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ResultCode.FILE_STORAGE_UNAVAILABLE, "读取上传文件失败");
        }
        checkMagic(ext, bytes);
        String hash = HashUtil.sha256(bytes);
        StoredFile stored = new StoredFile();
        stored.originalName = original;
        stored.extension = ext;
        stored.fileType = ext.toUpperCase(Locale.ROOT);
        stored.mimeType = file.getContentType();
        stored.size = bytes.length;
        stored.sha256 = hash;
        stored.storagePath = objectStorage.store(bytes, ext, hash);
        return stored;
    }

    /** 依据 storage_path 与 file_type 抽取纯文本（解析失败由调用方转换为 3004）；兼容本地历史路径 */
    public String extractText(String fileType, String storagePath) throws IOException {
        byte[] bytes = objectStorage.read(storagePath);
        String type = fileType == null ? "" : fileType.toUpperCase(Locale.ROOT);
        return switch (type) {
            case "TXT" -> new String(bytes, StandardCharsets.UTF_8);
            case "HTML", "HTM" -> Jsoup.parse(new String(bytes, StandardCharsets.UTF_8)).text();
            case "PDF" -> extractPdf(bytes);
            case "DOCX" -> extractDocx(bytes);
            case "DOC" -> extractDoc(bytes);
            case "XLS", "XLSX" -> extractExcel(bytes);
            default -> throw new IOException("未支持的解析类型: " + type);
        };
    }

    /** 依据原文定位符与存储后端删除文件：MinIO 对象走 MinIO 客户端，本地路径走文件删除（CR-013）。 */
    public boolean deleteStoredFile(String storageType, String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            return false;
        }
        String type = storageType == null ? "" : storageType.toUpperCase(Locale.ROOT);
        boolean minioPath = storagePath.startsWith("minio://");
        boolean minioBackend = "minio".equalsIgnoreCase(objectStorage.backend());
        if (("MINIO".equals(type) || minioPath) && !minioBackend) {
            // 当前实例没有 MinIO 客户端，不能把 minio:// 当本地路径删
            return false;
        }
        return objectStorage.delete(storagePath);
    }

    private void checkMagic(String ext, byte[] bytes) {
        boolean ok = switch (ext) {
            case "pdf" -> startsWith(bytes, "%PDF".getBytes(StandardCharsets.US_ASCII));
            case "docx", "xlsx" -> startsWith(bytes, new byte[]{0x50, 0x4B});
            case "doc", "xls" -> startsWith(bytes, new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
                    (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
            case "txt", "html", "htm" -> !startsWith(bytes, new byte[]{0x4D, 0x5A})
                    && !startsWith(bytes, new byte[]{0x7F, 0x45, 0x4C, 0x46});
            default -> false;
        };
        if (!ok) {
            throw new BusinessException(ResultCode.FILE_TYPE_UNSUPPORTED, "文件内容与扩展名不符或被安全策略拒绝");
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private String extractPdf(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(new RandomAccessReadBuffer(bytes))) {
            return new PDFTextStripper().getText(document);
        }
    }

    private String extractDocx(byte[] bytes) throws IOException {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            return extractor.getText();
        }
    }

    private String extractDoc(byte[] bytes) throws IOException {
        try (HWPFDocument document = new HWPFDocument(new ByteArrayInputStream(bytes));
             WordExtractor extractor = new WordExtractor(document)) {
            return String.join("\n", extractor.getParagraphText());
        }
    }

    private String extractExcel(byte[] bytes) throws IOException {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                Sheet sheet = workbook.getSheetAt(i);
                sb.append("【").append(sheet.getSheetName()).append("】\n");
                for (Row row : sheet) {
                    StringBuilder line = new StringBuilder();
                    for (Cell cell : row) {
                        if (line.length() > 0) {
                            line.append('\t');
                        }
                        line.append(cell.toString());
                    }
                    if (line.length() > 0) {
                        sb.append(line).append('\n');
                    }
                }
            }
            return sb.toString();
        }
    }

}
