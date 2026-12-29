package plotgenerator.importer;

import java.io.File;
import java.util.List;

public interface IVectorImporter {
    
    VectorGraphicsData importFile(File file) throws ImportException;
    
    boolean isFormatSupported(String format);
    
    List<String> getSupportedFormats();
    
    String getFormatName();
}
