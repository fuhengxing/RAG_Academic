package com.ai.ragadb.async;

import com.ai.ragadb.constants.DocumentChunkStatus;
import com.ai.ragadb.constants.DocumentStatus;
import com.ai.ragadb.constants.RedisKeyConstants;
import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.DocumentChunk;
import com.ai.ragadb.mapper.DocumentChunkMapper;
import com.ai.ragadb.mapper.DocumentMapper;
import com.ai.ragadb.rag.service.Bm25SearchService;
import com.ai.ragadb.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.opendataloader.pdf.api.Config;
import org.opendataloader.pdf.markdown.MarkdownGenerator;
import org.opendataloader.pdf.processors.DocumentProcessor;
import org.opendataloader.pdf.processors.ExtractionResult;
import org.springframework.ai.reader.ExtractedTextFormatter;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.verapdf.wcag.algorithms.entities.IObject;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;
import java.util.logging.Logger;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentVectorService {

    private static final Logger ODL_LOGGER = Logger.getLogger("org.opendataloader");

    /**
     * opendataloader 使用进程级静态容器（ThreadLocal 为主但存在共享状态），
     * 并发解析会互相污染，用信号量将解析阶段串行化。
     */
    private static final Semaphore ODL_SEMAPHORE = new Semaphore(1);

    static {
        ODL_LOGGER.setLevel(Level.WARNING);
    }

    private final DocumentChunkMapper documentChunkMapper;
    private final DocumentMapper documentMapper;
    private final VectorStore vectorStore;
    private final StringRedisTemplate stringRedisTemplate;
    private final Bm25SearchService bm25SearchService;

    /** token 估算（CL100K_BASE，与 embedding 模型同族，中文约 1 token/字） */
    private final TokenCountEstimator tokenCountEstimator = new JTokkitTokenCountEstimator();

    /** 每页提取结果 */
    private record PageText(int pageNumber, String text) {
    }

    /** markdown 小节：文本 + 所属章节路径 */
    private record Section(String path, String text) {
    }

    /** 切块单元：isTable=true 表示原子表格块（不参与 token 切分） */
    private record ChunkUnit(String text, boolean isTable) {
    }

    /** 表格行：以 | 开头（允许前导空白） */
    private static final java.util.regex.Pattern TABLE_ROW_PATTERN =
            java.util.regex.Pattern.compile("^\\s*\\|.*$");

    /** markdown 表格分隔行（| --- |、| :---: |） */
    private static final java.util.regex.Pattern TABLE_SEPARATOR_ROW_PATTERN =
            java.util.regex.Pattern.compile("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$");

    /** 表格原子块超过该字符数后按行切片（中文场景约 1500~2500 token） */
    private static final int MAX_TABLE_CHUNK_CHARS = 2500;

    /** 正文切块目标 token 数 */
    private static final int CHUNK_TOKEN_SIZE = 500;

    /** 相邻正文切块的重叠预算：上一块末段的尾部句子数（保证语义衔接，避免大段落整段重复） */
    private static final int OVERLAP_MAX_SENTENCES = 2;

    /** 重叠句子累计 token 上限（约一两句话） */
    private static final int OVERLAP_MAX_TOKENS = 80;

    /** 句子切分：中文标点直接切，英文标点需后跟空白（避免误切小数 3.14、缩写等） */
    private static final java.util.regex.Pattern SENTENCE_SPLIT_PATTERN =
            java.util.regex.Pattern.compile("(?<=[。？！；])|(?<=[.!?])(?=\\s|$)");

    /** markdown 标题行，如 "## 章节名" */
    private static final java.util.regex.Pattern HEADING_PATTERN =
            java.util.regex.Pattern.compile("^(#{1,6})\\s+(.*)$");

    /**
     * 编号式标题行（OpenDataLoader 有时不识别为 markdown 标题，需兜底）：
     * "1 系统架构"、"2.1 模块设计"、"- 2.2.2 算法流程"
     * 要求编号后跟中文/字母开头，避免误伤 "1 000" 这类数字正文
     */
    private static final java.util.regex.Pattern NUM_HEADING_PATTERN =
            java.util.regex.Pattern.compile("^[-*]?\\s*(\\d+(?:[.．、]\\d+)*)[.、]?\\s+([\\u4e00-\\u9fffA-Za-z].*)$");

    /** 编号式标题文本截断上限（"- 2.1 标题 标题（正文…" 这类行内合并场景） */
    private static final int NUM_HEADING_MAX_CHARS = 30;

    /** 标题有效性：至少含 3 个连续英文字母（用于识别英文标题） */
    private static final java.util.regex.Pattern LATIN_RUN =
            java.util.regex.Pattern.compile("[A-Za-z]{3,}");

    /**
     * 异步解析 PDF：读取 → 清洗 → 切块 → 落库待审核
     */
    @Async
    public void prepareChunksAsync(Long userId, Long knowledgeBaseId, Long documentId, String pdfId, Path file) {
        try {
            documentMapper.updateStatus(pdfId, DocumentStatus.PROCESSING, null);
            deleteStatusCache(pdfId);

            // 优先使用 OpenDataLoader（结构化解析：阅读顺序/标题/列表/表格），失败回退 PDFBox
            List<PageText> pages;
            try {
                pages = extractWithOpenDataLoader(file, pdfId);
                if (pages.isEmpty()) {
                    throw new RuntimeException("OpenDataLoader提取结果为空");
                }
                log.info("PDF解析完成(documentId={}, 共{}页, 使用OpenDataLoader)", documentId, pages.size());
            } catch (Exception e) {
                log.warn("OpenDataLoader解析失败(documentId={})，回退PDFBox。原因: {}", documentId, e.getMessage());
                pages = extractWithPdfBox(file);
            }

            List<DocumentChunk> chunks = new ArrayList<>();
            int chunkIndex = 0;
            // 标题栈跨页延续：下一页开头的续接内容继承上一页的章节上下文
            Map<Integer, String> headingStack = new HashMap<>();
            for (PageText page : pages) {
                // 按 markdown 标题层级切分为小节，每个切块携带所属章节路径
                for (Section section : parseSections(page.text(), headingStack)) {
                    for (ChunkUnit unit : splitTableAware(section.text())) {
                        if (unit.isTable()) {
                            chunks.add(newChunk(userId, knowledgeBaseId, documentId, chunkIndex++,
                                    page.pageNumber(), section.path(), unit.text()));
                            continue;
                        }
                        for (String part : splitParagraphs(unit.text())) {
                            chunks.add(newChunk(userId, knowledgeBaseId, documentId, chunkIndex++,
                                    page.pageNumber(), section.path(), part));
                        }
                    }
                }
            }
            if (chunks.isEmpty()) {
                documentMapper.updateStatus(pdfId, DocumentStatus.FAILED, "PDF切块结果为空");
                deleteStatusCache(pdfId);
                return;
            }

            // 删除竞态保护：解析期间文献可能已被用户删除，丢弃结果避免产生孤儿切块
            if (documentMapper.selectById(documentId) == null) {
                log.warn("文献已被删除，丢弃解析结果 documentId={}", documentId);
                deleteStatusCache(pdfId);
                return;
            }

            documentChunkMapper.batchInsert(chunks);
            documentMapper.updateChunkCount(pdfId, chunks.size());
            documentMapper.updateStatus(pdfId, DocumentStatus.REVIEW_REQUIRED, null);
            deleteStatusCache(pdfId);
            log.info("PDF切块完成 documentId={}, chunkCount={}", documentId, chunks.size());
        } catch (Exception e) {
            log.error("PDF处理失败 documentId={}", documentId, e);
            documentMapper.updateStatus(pdfId, DocumentStatus.FAILED, e.getMessage());
            deleteStatusCache(pdfId);
        }
    }

    /**
     * OpenDataLoader 结构化解析：XY-Cut 阅读顺序 + 标题/列表/表格识别，输出按页 markdown
     */
    private List<PageText> extractWithOpenDataLoader(Path file, String pdfId) throws Exception {
        ODL_SEMAPHORE.acquire();
        try {
            Config config = new Config();
            config.setReadingOrder(Config.READING_ORDER_XYCUT);
            config.setKeepLineBreaks(false);
            config.setImageOutput(Config.IMAGE_OUTPUT_OFF);
            config.setGenerateMarkdown(true);
            // 页间标记，用于从 md 文件切分页面
            config.setMarkdownPageSeparator("\n\n<!--PAGE_SEPARATOR-->\n\n");
            config.setThreads(Math.min(4, Runtime.getRuntime().availableProcessors()));

            ExtractionResult result = DocumentProcessor.extractContents(file.toString(), config);
            List<List<IObject>> contents = result.getContents();

            // 1. 生成完整 markdown 文件（与 PDF 同目录，作为检阅产物与解析来源）
            Path mdFile = file.resolveSibling(getBaseName(file) + ".md");
            try (java.io.Writer w = java.nio.file.Files.newBufferedWriter(mdFile, java.nio.charset.StandardCharsets.UTF_8);
                 MarkdownGenerator generator = new MarkdownGenerator(w, config)) {
                generator.writeToMarkdown(contents);
            }
            documentMapper.updateMdPath(pdfId, mdFile.toString());
            log.info("Markdown 文件已生成: {}", mdFile);

            // 2. 从 md 文件解析内容（按页标记切分）
            String fullMd = java.nio.file.Files.readString(mdFile, java.nio.charset.StandardCharsets.UTF_8);
            String[] fragments = fullMd.split(java.util.regex.Pattern.quote("<!--PAGE_SEPARATOR-->"), -1);
            // 去掉文件末尾因收尾分隔符产生的空片段
            if (fragments.length > 1 && fragments[fragments.length - 1].isBlank()) {
                fragments = java.util.Arrays.copyOf(fragments, fragments.length - 1);
            }
            // OpenDataLoader 在文档开头也会输出一个分隔符，首个空片段不占页码
            int offset = fragments.length > 0 && fragments[0].isBlank() ? 1 : 0;
            List<PageText> pages = new ArrayList<>();
            for (int i = offset; i < fragments.length; i++) {
                String text = cleanPdfText(fragments[i]);
                if (!text.isBlank()) {
                    pages.add(new PageText(i + 1 - offset, text));
                }
            }
            return pages;
        } finally {
            // extractContents 不会自动关闭 veraPDF 的 PDDocument（只有 processFileWithResult 会），
            // 不手动释放会在 Windows 上锁住 PDF 文件，导致删除文献时文件无法删除。
            // closePdfResources 在 2.5.0 中是 private，用反射调用（版本升级时需核对）
            try {
                java.lang.reflect.Method close =
                        DocumentProcessor.class.getDeclaredMethod("closePdfResources");
                close.setAccessible(true);
                close.invoke(null);
            } catch (Exception e) {
                log.warn("OpenDataLoader 资源释放失败", e);
            }
            ODL_SEMAPHORE.release();
        }
    }

    /**
     * 将一页 markdown 按标题层级拆分为小节，每节携带完整章节路径。
     * headingStack 在页面之间延续（上一页末尾的章节上下文带到下一页）。
     * 标题本身保留在小节文本中，章节路径进入切块元数据。
     */
    private List<Section> parseSections(String pageMarkdown, Map<Integer, String> headingStack) {
        List<Section> sections = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int sectionStart = 0; // 0 表示尚未进入任何小节
        int levelAtStart = 0;

        for (String line : pageMarkdown.split("\n", -1)) {
            // 1. markdown 标题行（#/##/###）
            java.util.regex.Matcher m = HEADING_PATTERN.matcher(line);
            int level = 0;
            String headingText = null;
            if (m.matches()) {
                level = m.group(1).length();
                headingText = cleanHeading(m.group(2));
            } else {
                // 2. 编号式标题行兜底（OpenDataLoader 未识别的章节标题）
                java.util.regex.Matcher nm = NUM_HEADING_PATTERN.matcher(line);
                if (nm.matches()) {
                    String num = nm.group(1);
                    level = Math.min(num.split("[.．、]").length, 6);
                    String text = nm.group(2);
                    // 中文标题才按首个空格截断（处理 "- 2.1 标题 标题（正文…" 行内合并）；
                    // 英文标题保留完整（如 "Introduction: Automated Reasoning..."）
                    if (containsCjk(text)) {
                        int sp = text.indexOf(' ');
                        if (sp > 0) {
                            text = text.substring(0, sp);
                        }
                    }
                    if (text.length() > NUM_HEADING_MAX_CHARS) {
                        text = text.substring(0, NUM_HEADING_MAX_CHARS);
                    }
                    headingText = cleanHeading(text);
                }
            }
            if (headingText != null && !headingText.isBlank() && isValidHeading(headingText)) {
                if (sectionStart > 0) {
                    sections.add(new Section(buildSectionPath(headingStack, levelAtStart), current.toString()));
                    current = new StringBuilder();
                } else if (!current.toString().isBlank()) {
                    // 本页首个标题之前的正文：继承上一页的章节上下文
                    sections.add(new Section(buildSectionPath(headingStack, 0), current.toString()));
                    current = new StringBuilder();
                }
                // 更新标题栈：当前级别覆盖，更深级别清空（标题文本已清洗）
                headingStack.put(level, headingText);
                for (int l = level + 1; l <= 6; l++) {
                    headingStack.remove(l);
                }
                sectionStart = 1;
                levelAtStart = level;
            }
            current.append(line).append("\n");
        }
        if (!current.toString().isBlank()) {
            sections.add(new Section(
                    sectionStart > 0 ? buildSectionPath(headingStack, levelAtStart) : buildSectionPath(headingStack, 0),
                    current.toString()));
        }
        return sections;
    }

    /** 构造待审核切块 */
    private DocumentChunk newChunk(Long userId, Long knowledgeBaseId, Long documentId, int chunkIndex,
                                   int pageNumber, String sectionPath, String text) {
        return new DocumentChunk()
                .setUserId(userId)
                .setKnowledgeBaseId(knowledgeBaseId)
                .setDocumentId(documentId)
                .setChunkIndex(chunkIndex)
                .setPageNumber(pageNumber)
                .setSectionPath(sectionPath)
                .setOriginalContent(text)
                .setContent(text)
                .setEnabled(true)
                .setStatus(DocumentChunkStatus.PENDING_REVIEW);
    }

    /**
     * 将小节文本按原顺序拆为文本段与原子表格块。
     * markdown 表格（连续以 | 开头的行）不参与 token 切分，避免表格被切成失去表头的碎片。
     */
    private List<ChunkUnit> splitTableAware(String sectionText) {
        List<ChunkUnit> units = new ArrayList<>();
        List<String> buffer = new ArrayList<>();
        List<String> table = new ArrayList<>();

        for (String line : sectionText.split("\n", -1)) {
            if (TABLE_ROW_PATTERN.matcher(line).matches()) {
                if (!buffer.isEmpty()) {
                    units.add(new ChunkUnit(String.join("\n", buffer), false));
                    buffer.clear();
                }
                table.add(line);
            } else {
                if (!table.isEmpty()) {
                    units.addAll(splitTable(table));
                    table.clear();
                }
                buffer.add(line);
            }
        }
        if (!buffer.isEmpty()) {
            units.add(new ChunkUnit(String.join("\n", buffer), false));
        }
        if (!table.isEmpty()) {
            units.addAll(splitTable(table));
        }
        return units;
    }

    /**
     * 表格块原子化：整体不超过阈值时直接作为一块；
     * 超长表格按行切片，每片保留表头与分隔行，避免下半块失去列含义。
     */
    private List<ChunkUnit> splitTable(List<String> rows) {
        List<ChunkUnit> units = new ArrayList<>();
        if (isBareTable(rows)) {
            return units; // 纯边框空表格（流程图误判产物）无信息量，直接丢弃
        }
        if (rows.size() <= 2 || rows.stream().mapToInt(String::length).sum() <= MAX_TABLE_CHUNK_CHARS) {
            units.add(new ChunkUnit(String.join("\n", rows), true));
            return units;
        }
        // 表头 = 第 1 行 + 分隔行（若第 2 行是分隔行），否则仅第 1 行
        List<String> header = new ArrayList<>();
        header.add(rows.get(0));
        int dataStart = 1;
        if (rows.size() > 1 && TABLE_SEPARATOR_ROW_PATTERN.matcher(rows.get(1)).matches()) {
            header.add(rows.get(1));
            dataStart = 2;
        }
        int headerLen = header.stream().mapToInt(String::length).sum();
        List<String> current = new ArrayList<>(header);
        int size = headerLen;
        for (int i = dataStart; i < rows.size(); i++) {
            if (size + rows.get(i).length() > MAX_TABLE_CHUNK_CHARS && current.size() > header.size()) {
                units.add(new ChunkUnit(String.join("\n", current), true));
                current = new ArrayList<>(header);
                size = headerLen;
            }
            current.add(rows.get(i));
            size += rows.get(i).length();
        }
        if (!current.isEmpty()) {
            units.add(new ChunkUnit(String.join("\n", current), true));
        }
        return units;
    }

    /** 纯边框表格：去掉 | - : 空白后无任何内容（OpenDataLoader 对流程图形状的误判产物） */
    private boolean isBareTable(List<String> rows) {
        for (String row : rows) {
            if (!row.replaceAll("[|\\-:\\s]", "").isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 段落原子化切分：段落（空行分隔）永不跨块，贪心合并段落使块接近 CHUNK_TOKEN_SIZE。
     * 相邻块之间拼接上一块末段的尾部 1-2 句话作为重叠（token 预算 OVERLAP_MAX_TOKENS），
     * 保证语义衔接的同时避免大段落被整段重复。
     * 超长单段落单独成块（原子性优先），不受 token 上限约束。
     */
    private List<String> splitParagraphs(String text) {
        List<String> paragraphs = new ArrayList<>();
        for (String para : text.split("\n\n", -1)) {
            if (!para.isBlank()) {
                paragraphs.add(para);
            }
        }
        if (paragraphs.isEmpty()) {
            return List.of();
        }

        int[] tokens = new int[paragraphs.size()];
        for (int i = 0; i < paragraphs.size(); i++) {
            tokens[i] = tokenCountEstimator.estimate(paragraphs.get(i));
        }

        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < paragraphs.size()) {
            int end = start;
            int sum = 0;
            for (; end < paragraphs.size(); end++) {
                if (sum + tokens[end] > CHUNK_TOKEN_SIZE && end > start) {
                    break;
                }
                sum += tokens[end];
            }
            String chunk = String.join("\n\n", paragraphs.subList(start, end));
            if (start > 0) {
                String overlap = buildOverlap(paragraphs.get(start - 1));
                if (!overlap.isBlank()) {
                    chunk = overlap + "\n\n" + chunk;
                }
            }
            chunks.add(chunk);
            if (end >= paragraphs.size()) {
                break;
            }
            start = end;
        }
        return chunks;
    }

    /** 提取段落尾部的 1-2 句作为重叠（最后一句即使超预算也整句保留，保证句子完整） */
    private String buildOverlap(String paragraph) {
        String[] sentences = SENTENCE_SPLIT_PATTERN.split(paragraph);
        StringBuilder overlap = new StringBuilder();
        int tokens = 0;
        int taken = 0;
        for (int i = sentences.length - 1; i >= 0 && taken < OVERLAP_MAX_SENTENCES; i--) {
            String s = sentences[i];
            if (s.isBlank()) {
                continue;
            }
            int t = tokenCountEstimator.estimate(s);
            if (!overlap.isEmpty() && tokens + t > OVERLAP_MAX_TOKENS) {
                break;
            }
            tokens += t;
            taken++;
            overlap.insert(0, s);
        }
        return overlap.toString();
    }

    /** 从标题栈生成 "层级1 > 层级2" 路径，最深到当前小节标题 */
    private String buildSectionPath(Map<Integer, String> headingStack, int deepestLevel) {
        List<String> parts = new ArrayList<>();
        for (int l = 1; l <= Math.max(deepestLevel, 6); l++) {
            String h = headingStack.get(l);
            if (h != null && !h.isBlank()) {
                parts.add(h);
            }
        }
        return String.join(" > ", parts);
    }

    /** 数字编号前缀："1"、"1.2"、"2.1"、"#1"、"##2.1" */
    private static final java.util.regex.Pattern NUMBER_PREFIX =
            java.util.regex.Pattern.compile("^[#]+\\s*|^\\d+([.．、]\\d+)*[.．、]?\\s*");

    /** 中文编号前缀："一、"、"（一）"、"1、" 等（必须带分隔符，避免误删"一维"这类词） */
    private static final java.util.regex.Pattern CN_NUMBER_PREFIX =
            java.util.regex.Pattern.compile("^[（(]?[一二三四五六七八九十]+[)）]、.．]+\\s*");

    /** 是否含中文字符 */
    private boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    /** 标题有效性过滤：至少含 2 个汉字，或含 3+ 连续英文字母；过滤公式/符号误标 */
    private boolean isValidHeading(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        int cjk = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                cjk++;
            }
        }
        return cjk >= 2 || LATIN_RUN.matcher(text).find();
    }

    /** 清洗章节标题：NFKC 统一字符（修复 Kangxi 部首等字体怪字符）+ 去掉编号前缀 */
    private String cleanHeading(String raw) {
        if (raw == null) {
            return "";
        }
        String t = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC).trim();
        t = NUMBER_PREFIX.matcher(t).replaceFirst("");
        t = CN_NUMBER_PREFIX.matcher(t).replaceFirst("");
        // 压缩内部连续空白
        t = t.replaceAll("\\s+", " ").trim();
        return t;
    }

    /** 文件名去扩展名 */
    private String getBaseName(Path file) {
        String name = file.getFileName().toString();
        int idx = name.lastIndexOf('.');
        return idx > 0 ? name.substring(0, idx) : name;
    }

    /**
     * PDFBox 回退路径：Spring AI PagePdfDocumentReader 按页提取纯文本
     */
    private List<PageText> extractWithPdfBox(Path file) {
        Resource resource = new FileSystemResource(file);
        PagePdfDocumentReader reader = new PagePdfDocumentReader(
                resource,
                PdfDocumentReaderConfig.builder()
                        .withPageExtractedTextFormatter(ExtractedTextFormatter.defaults())
                        .withPagesPerDocument(1)
                        .build());
        List<org.springframework.ai.document.Document> pages = reader.read();
        if (pages.isEmpty()) {
            throw new RuntimeException("PDF读取结果为空");
        }
        List<PageText> result = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            org.springframework.ai.document.Document doc = pages.get(i);
            Object pageNumber = doc.getMetadata().get("page_number");
            if (pageNumber == null) {
                pageNumber = doc.getMetadata().get("pageNumber");
            }
            String text = cleanPdfText(doc.getText());
            if (!text.isBlank()) {
                result.add(new PageText(pageNumber != null ? (Integer) pageNumber : i + 1, text));
            }
        }
        return result;
    }

    /**
     * 确认切块后写入向量库（仅允许 REVIEW_REQUIRED → READY）
     */
    public void indexReviewedChunks(Long userId, Long knowledgeBaseId, Long documentId, String pdfId) {
        try {
            Document document = documentMapper.selectById(documentId);
            if (!DocumentStatus.REVIEW_REQUIRED.equals(document.getStatus())) {
                throw new RuntimeException("当前状态不允许写入向量库, 状态:" + document.getStatus());
            }
            documentMapper.updateStatus(pdfId, DocumentStatus.INDEXING, null);
            deleteStatusCache(pdfId);

            List<DocumentChunk> enabledChunks = documentChunkMapper.selectEnabledByDocumentId(documentId);
            if (enabledChunks.isEmpty()) {
                throw new RuntimeException("没有启用的切块，无法写入向量库");
            }

            List<org.springframework.ai.document.Document> documents = buildVectorDocuments(document, enabledChunks);
            vectorStore.add(documents);
            for (DocumentChunk chunk : enabledChunks) {
                documentChunkMapper.updateIndexed(chunk.getId(), pdfId + "_" + chunk.getId());
            }
            documentMapper.markIndexed(pdfId);
            deleteStatusCache(pdfId);
            bm25SearchService.evict(knowledgeBaseId);
            log.info("向量库写入完成 documentId={}, chunkCount={}", documentId, documents.size());
        } catch (Exception e) {
            log.error("向量库写入失败 documentId={}", documentId, e);
            documentMapper.updateStatus(pdfId, DocumentStatus.FAILED, e.getMessage());
            deleteStatusCache(pdfId);
            throw e;
        }
    }

    /**
     * READY 状态下重建向量（先删旧向量，再写入启用切块）
     */
    public void reindexChunks(Long userId, Long knowledgeBaseId, Long documentId, String pdfId) {
        Document document = documentMapper.selectById(documentId);
        if (document == null) {
            throw new RuntimeException("文献不存在");
        }
        if (!DocumentStatus.READY.equals(document.getStatus())) {
            throw new RuntimeException("当前状态不允许重新写入向量库, 状态:" + document.getStatus());
        }

        List<DocumentChunk> chunks = documentChunkMapper.selectByDocumentId(documentId);
        List<String> oldDocIds = new ArrayList<>();
        for (DocumentChunk chunk : chunks) {
            if (chunk.getVectorDocId() != null && !chunk.getVectorDocId().isBlank()) {
                oldDocIds.add(chunk.getVectorDocId());
            }
        }
        if (!oldDocIds.isEmpty()) {
            vectorStore.delete(oldDocIds);
        }

        List<DocumentChunk> enabledChunks = documentChunkMapper.selectEnabledByDocumentId(documentId);
        if (enabledChunks.isEmpty()) {
            throw new RuntimeException("没有启用的切块，无法重新写入向量库");
        }

        List<org.springframework.ai.document.Document> documents = buildVectorDocuments(document, enabledChunks);
        vectorStore.add(documents);
        for (DocumentChunk chunk : enabledChunks) {
            documentChunkMapper.updateIndexed(chunk.getId(), pdfId + "_" + chunk.getId());
        }
        documentChunkMapper.clearVectorDocIdForDisabled(documentId);
        documentMapper.markIndexed(pdfId);
        deleteStatusCache(pdfId);
        bm25SearchService.evict(knowledgeBaseId);
        log.info("向量库重建完成 documentId={}, chunkCount={}", documentId, documents.size());
    }

    /**
     * 删除单个切块的向量（删除切块时调用）
     */
    public void deleteVectorDoc(String vectorDocId) {
        if (vectorDocId == null || vectorDocId.isBlank()) {
            return;
        }
        vectorStore.delete(List.of(vectorDocId));
    }

    /**
     * 批量删除向量（按1000分批）
     */
    public void deleteDocVectors(List<String> vectorDocIds) {
        if (vectorDocIds == null || vectorDocIds.isEmpty()) {
            return;
        }
        for (int i = 0; i < vectorDocIds.size(); i += 1000) {
            vectorStore.delete(vectorDocIds.subList(i, Math.min(i + 1000, vectorDocIds.size())));
        }
    }

    private static final Set<String> RESERVED_VECTOR_KEYS = Set.of(
            "user_id", "knowledge_base_id", "document_id", "chunk_id", "chunk_index",
            "page_number", "document_name", "section_path");

    private List<org.springframework.ai.document.Document> buildVectorDocuments(Document document, List<DocumentChunk> chunks) {
        List<org.springframework.ai.document.Document> documents = new ArrayList<>();
        String documentName = document.getTitle() != null && !document.getTitle().isBlank()
                ? document.getTitle() : document.getOriginalName();
        for (DocumentChunk chunk : chunks) {
            String vectorDocId = document.getPdfId() + "_" + chunk.getId();
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("user_id", String.valueOf(document.getUserId()));
            metadata.put("knowledge_base_id", String.valueOf(document.getKnowledgeBaseId()));
            metadata.put("document_id", document.getPdfId());
            metadata.put("chunk_id", String.valueOf(chunk.getId()));
            metadata.put("chunk_index", chunk.getChunkIndex());
            metadata.put("document_name", documentName);
            if (chunk.getPageNumber() != null) {
                metadata.put("page_number", chunk.getPageNumber());
            }
            if (chunk.getSectionPath() != null && !chunk.getSectionPath().isBlank()) {
                metadata.put("section_path", chunk.getSectionPath());
            }
            // 合并用户编辑的切块元数据（跳过保留键）
            Map<String, Object> custom = JsonUtils.readMap(chunk.getMetadataJson());
            if (custom != null) {
                for (Map.Entry<String, Object> entry : custom.entrySet()) {
                    if (!RESERVED_VECTOR_KEYS.contains(entry.getKey()) && entry.getValue() != null) {
                        metadata.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            documents.add(new org.springframework.ai.document.Document(vectorDocId, chunk.getContent(), metadata));
        }
        return documents;
    }

    private void deleteStatusCache(String pdfId) {
        if (pdfId == null || pdfId.isBlank()) {
            return;
        }
        stringRedisTemplate.delete(RedisKeyConstants.DOC_STATUS_KEY_PREFIX + pdfId);
    }

    /**
     * 文本清洗：处理 markdown 输出中的常见噪音，保留结构标记（标题/列表/表格）
     */
    private String cleanPdfText(String text) {
        if (text == null) {
            return "";
        }
        return text
                .replaceAll("(?i)<br\\s*/?>", " ")   // 表格单元格内的换行标签
                .replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]", "") // 控制字符
                .replaceAll("\\n{3,}", "\n\n")        // 压缩连续空行
                .trim();
    }
}
