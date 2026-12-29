package plotgenerator.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

import plotgenerator.importer.IVectorImporter;
import plotgenerator.importer.SVGImporter;
import plotgenerator.importer.DXFImporter;
import plotgenerator.importer.ImportException;
import plotgenerator.importer.VectorGraphicsData;

public class ImporterTest {
    
    private File tempDir;
    
    @BeforeEach
    public void setUp() throws IOException {
        tempDir = new File(System.getProperty("java.io.tmpdir"), "plotgenerator_test");
        if (!tempDir.exists()) {
            tempDir.mkdirs();
        }
    }
    
    @Test
    public void testSVGImporterSupportedFormats() {
        IVectorImporter importer = new SVGImporter();
        
        assertTrue(importer.isFormatSupported("svg"));
        assertTrue(importer.isFormatSupported("SVG"));
        assertFalse(importer.isFormatSupported("dxf"));
        assertFalse(importer.isFormatSupported("pdf"));
        
        assertEquals("SVG", importer.getFormatName());
        assertTrue(importer.getSupportedFormats().contains("svg"));
    }
    
    @Test
    public void testDXFImporterSupportedFormats() {
        IVectorImporter importer = new DXFImporter();
        
        assertTrue(importer.isFormatSupported("dxf"));
        assertTrue(importer.isFormatSupported("DXF"));
        assertFalse(importer.isFormatSupported("svg"));
        
        assertEquals("DXF", importer.getFormatName());
        assertTrue(importer.getSupportedFormats().contains("dxf"));
    }
    
    @Test
    public void testSVGImportSimpleRect() throws IOException, ImportException {
        File svgFile = createSimpleSVGFile();
        
        IVectorImporter importer = new SVGImporter();
        VectorGraphicsData data = importer.importFile(svgFile);
        
        assertNotNull(data);
        assertEquals("SVG", data.getFormat());
        assertTrue(data.getPathCount() > 0);
        
        svgFile.delete();
    }
    
    @Test
    public void testImportNonExistentFile() {
        IVectorImporter importer = new SVGImporter();
        
        assertThrows(ImportException.class, () -> {
            importer.importFile(new File("nonexistent.svg"));
        });
    }
    
    @Test
    public void testImportUnsupportedFormat() throws IOException {
        File txtFile = new File(tempDir, "test.txt");
        try (FileWriter writer = new FileWriter(txtFile)) {
            writer.write("test content");
        }
        
        IVectorImporter importer = new SVGImporter();
        
        assertThrows(ImportException.class, () -> {
            importer.importFile(txtFile);
        });
        
        txtFile.delete();
    }
    
    private File createSimpleSVGFile() throws IOException {
        File svgFile = new File(tempDir, "test_simple.svg");
        
        String svgContent = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"200\">\n" +
                "  <rect x=\"10\" y=\"10\" width=\"100\" height=\"100\" fill=\"red\"/>\n" +
                "  <circle cx=\"150\" cy=\"150\" r=\"30\" fill=\"blue\"/>\n" +
                "</svg>";
        
        try (FileWriter writer = new FileWriter(svgFile)) {
            writer.write(svgContent);
        }
        
        return svgFile;
    }
}
