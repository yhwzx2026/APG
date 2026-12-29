package plotgenerator.importer;

public class ImportException extends Exception {
    private static final long serialVersionUID = 1L;
    
    private String errorCode;
    private String filePath;

    public ImportException(String message) {
        super(message);
    }

    public ImportException(String message, Throwable cause) {
        super(message, cause);
    }

    public ImportException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ImportException(String errorCode, String message, String filePath) {
        super(message);
        this.errorCode = errorCode;
        this.filePath = filePath;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getFilePath() {
        return filePath;
    }

    public static ImportException unsupportedFormat(String format) {
        return new ImportException("ERR-VI-001", 
            "不支持的文件格式: " + format);
    }

    public static ImportException fileCorrupted(String filePath, Throwable cause) {
        return new ImportException("ERR-VI-002", 
            "文件损坏或格式错误: " + filePath, filePath);
    }

    public static ImportException outOfMemory(String filePath) {
        return new ImportException("ERR-VI-003", 
            "内存不足，无法导入文件: " + filePath, filePath);
    }

    public static ImportException fileNotFound(String filePath) {
        return new ImportException("ERR-VI-004", 
            "文件不存在: " + filePath, filePath);
    }

    public static ImportException parseError(String filePath, String detail) {
        return new ImportException("ERR-VI-005", 
            "解析错误: " + detail + " (文件: " + filePath + ")", filePath);
    }
}
