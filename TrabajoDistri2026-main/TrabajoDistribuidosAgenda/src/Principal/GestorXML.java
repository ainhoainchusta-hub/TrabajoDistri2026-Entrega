package Principal;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

public class GestorXML {

    private static final String FICHERO_BACKUP = "agenda_backup.xml";
    private static final String FICHERO_HISTORIAL = "historial.txt";
    private static final String RUTA_DTD = "agenda.dtd";
    private static final DateTimeFormatter FORMATO_FECHA = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    /**
     * Crea una fábrica DOM segura frente a vulnerabilidades XXE.
     *
     * @pre true.
     * @post Devuelve un DocumentBuilderFactory con entidades externas deshabilitadas y validación según validarDTD.
     */
    private static DocumentBuilderFactory crearFactorySegura(boolean validarDTD) throws ParserConfigurationException {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        if (!validarDTD) {
            dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        }
        dbf.setValidating(validarDTD);
        return dbf;
    }

    /**
     * Construye un árbol DOM en memoria a partir de una lista de eventos.
     *
     * @pre eventos != null && cada elemento de eventos tiene id, titulo, inicio, fin, tipo y creador no nulos.
     * @post Devuelve un objeto Document válido que representa el árbol XML completo bajo la etiqueta raíz <agenda>.
     */
    public static Document construirDOM(List<Evento> eventos) throws ParserConfigurationException {
        DocumentBuilderFactory dbf = crearFactorySegura(false);
        DocumentBuilder db = dbf.newDocumentBuilder();
        Document doc = db.newDocument();

        Element raiz = doc.createElement("agenda");
        doc.appendChild(raiz);

        for (Evento ev : eventos) {
            Element nodoEvento = doc.createElement("evento");
            nodoEvento.setAttribute("id", ev.getId());
            nodoEvento.setAttribute("tipo", ev.getTipo());
            nodoEvento.setAttribute("creador", ev.getCreador());
            nodoEvento.setAttribute("version", String.valueOf(ev.getVersion()));

            Element titulo = doc.createElement("titulo");
            titulo.setTextContent(ev.getTitulo());
            nodoEvento.appendChild(titulo);

            if (ev.getDescripcion() != null && !ev.getDescripcion().isEmpty()) {
                Element desc = doc.createElement("descripcion");
                desc.setTextContent(ev.getDescripcion());
                nodoEvento.appendChild(desc);
            }

            Element fechaIni = doc.createElement("fecha_inicio");
            fechaIni.setTextContent(ev.getInicio().toLocalDate().toString());
            nodoEvento.appendChild(fechaIni);

            Element horaIni = doc.createElement("hora_inicio");
            horaIni.setTextContent(ev.getInicio().toLocalTime().toString());
            nodoEvento.appendChild(horaIni);

            Element fechaFin = doc.createElement("fecha_fin");
            fechaFin.setTextContent(ev.getFin().toLocalDate().toString());
            nodoEvento.appendChild(fechaFin);

            Element horaFin = doc.createElement("hora_fin");
            horaFin.setTextContent(ev.getFin().toLocalTime().toString());
            nodoEvento.appendChild(horaFin);

            Element participantes = doc.createElement("participantes");
            for (String user : ev.getParticipantes()) {
                Element u = doc.createElement("usuario");
                u.setTextContent(user);
                participantes.appendChild(u);
            }
            nodoEvento.appendChild(participantes);

            if (!ev.getAdjuntos().isEmpty()) {
                Element adjuntos = doc.createElement("adjuntos");
                for (Evento.Adjunto adj : ev.getAdjuntos()) {
                    Element a = doc.createElement("adjunto");
                    a.setAttribute("categoria", adj.getCategoria());
                    a.setAttribute("tamano", String.valueOf(adj.getTamano()));
                    a.setTextContent(adj.getNombre());
                    adjuntos.appendChild(a);
                }
                nodoEvento.appendChild(adjuntos);
            }

            raiz.appendChild(nodoEvento);
        }
        return doc;
    }

    /**
     * Guarda la lista completa de eventos de forma atómica en el fichero de copia de seguridad XML en disco,
     * incluyendo la referencia al DTD externo.
     *
     * @pre eventos != null.
     * @post El fichero "agenda_backup.xml" queda creado o reemplazado atómicamente en UTF-8,
     *       indentado y referenciando a "agenda.dtd".
     */
    public static synchronized void guardarBackupXML(List<Evento> eventos)
            throws ParserConfigurationException, TransformerException, IOException {
        Document doc = construirDOM(eventos);

        TransformerFactory tf = TransformerFactory.newInstance();
        tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Transformer transformer = tf.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.DOCTYPE_SYSTEM, RUTA_DTD);

        Path temporal = Paths.get(FICHERO_BACKUP + ".tmp");
        Path destino = Paths.get(FICHERO_BACKUP);

        try (OutputStream os = Files.newOutputStream(temporal)) {
            transformer.transform(new DOMSource(doc), new StreamResult(os));
        }

        try {
            Files.move(temporal, destino, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporal, destino, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Convierte una lista de eventos en una cadena XML para enviarla por la red (sin DTD).
     *
     * @pre eventos != null.
     * @post Devuelve un String con el XML completo bien formado en UTF-8 sin declaración DOCTYPE.
     */
    public static String exportarAStringXML(List<Evento> eventos)
            throws ParserConfigurationException, TransformerException {
        return exportarAStringXML(eventos, false);
    }

    /**
     * Convierte una lista de eventos en una cadena XML indicando si debe incluir la referencia al DTD.
     *
     * @pre eventos != null.
     * @post Devuelve un String con el XML completo en UTF-8; si incluirDTD es true,
     *       añade la declaración DOCTYPE apuntando a "agenda.dtd".
     */
    public static String exportarAStringXML(List<Evento> eventos, boolean incluirDTD)
            throws ParserConfigurationException, TransformerException {
        Document doc = construirDOM(eventos);

        TransformerFactory tf = TransformerFactory.newInstance();
        tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Transformer transformer = tf.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        if (incluirDTD) {
            transformer.setOutputProperty(OutputKeys.DOCTYPE_SYSTEM, RUTA_DTD);
        }

        StringWriter writer = new StringWriter();
        transformer.transform(new DOMSource(doc), new StreamResult(writer));
        return writer.toString();
    }

    /**
     * Carga y valida la agenda desde un fichero XML en disco contra su DTD si se indica.
     *
     * @pre rutaFichero != null && !rutaFichero.isEmpty().
     * @post Si el fichero existe y es válido, devuelve la lista de objetos Evento reconstruidos.
     *       Si el fichero no existe, devuelve una lista vacía. Si no cumple el DTD, lanza SAXException.
     */
    public static List<Evento> cargarDesdeXML(String rutaFichero, boolean validarDTD)
            throws ParserConfigurationException, SAXException, IOException {
        File fichero = new File(rutaFichero);
        List<Evento> lista = new ArrayList<>();
        if (!fichero.exists()) {
            return lista;
        }

        DocumentBuilderFactory dbf = crearFactorySegura(validarDTD);
        DocumentBuilder db = dbf.newDocumentBuilder();

        if (validarDTD) {
            db.setErrorHandler(new ErrorHandler() {
                @Override
                public void warning(SAXParseException e) throws SAXException { throw e; }
                @Override
                public void error(SAXParseException e) throws SAXException { throw e; }
                @Override
                public void fatalError(SAXParseException e) throws SAXException { throw e; }
            });
        }

        Document doc = db.parse(fichero);
        return parsearDocumento(doc);
    }

    /**
     * Reconstruye la lista de eventos a partir de un String XML recibido por socket.
     *
     * @pre xmlTexto != null && xmlTexto es un documento XML bien formado.
     * @post Devuelve una lista de objetos Evento con todos sus campos, participantes y adjuntos extraídos.
     */
    public static List<Evento> cargarDesdeStringXML(String xmlTexto)
            throws ParserConfigurationException, SAXException, IOException {
        DocumentBuilderFactory dbf = crearFactorySegura(false);
        DocumentBuilder db = dbf.newDocumentBuilder();
        Document doc = db.parse(new ByteArrayInputStream(xmlTexto.getBytes(StandardCharsets.UTF_8)));
        return parsearDocumento(doc);
    }

    /**
     * Método auxiliar interno que recorre los nodos <evento> de un Document DOM.
     *
     * @pre doc != null.
     * @post Devuelve la lista de objetos Evento extraídos del árbol DOM.
     */
    private static List<Evento> parsearDocumento(Document doc) {
        List<Evento> lista = new ArrayList<>();
        NodeList nodosEvento = doc.getElementsByTagName("evento");

        for (int i = 0; i < nodosEvento.getLength(); i++) {
            Element el = (Element) nodosEvento.item(i);

            String id = el.getAttribute("id");
            String tipo = el.getAttribute("tipo");
            String creador = el.getAttribute("creador");
            int version = Integer.parseInt(el.getAttribute("version"));

            String titulo = el.getElementsByTagName("titulo").item(0).getTextContent();
            String desc = "";
            if (el.getElementsByTagName("descripcion").getLength() > 0) {
                desc = el.getElementsByTagName("descripcion").item(0).getTextContent();
            }

            String fIni = el.getElementsByTagName("fecha_inicio").item(0).getTextContent();
            String hIni = el.getElementsByTagName("hora_inicio").item(0).getTextContent();
            String fFin = el.getElementsByTagName("fecha_fin").item(0).getTextContent();
            String hFin = el.getElementsByTagName("hora_fin").item(0).getTextContent();

            LocalDateTime inicio = LocalDateTime.parse(fIni + "T" + hIni);
            LocalDateTime fin = LocalDateTime.parse(fFin + "T" + hFin);

            Evento ev = new Evento(id, titulo, desc, inicio, fin, tipo, creador, version);

            NodeList usuarios = el.getElementsByTagName("usuario");
            for (int j = 0; j < usuarios.getLength(); j++) {
                ev.addParticipante(usuarios.item(j).getTextContent());
            }

            NodeList adjuntos = el.getElementsByTagName("adjunto");
            for (int j = 0; j < adjuntos.getLength(); j++) {
                Element adjEl = (Element) adjuntos.item(j);
                String cat = adjEl.getAttribute("categoria");
                long tam = Long.parseLong(adjEl.getAttribute("tamano"));
                String nombre = adjEl.getTextContent();
                ev.addAdjunto(new Evento.Adjunto(nombre, cat, tam));
            }

            lista.add(ev);
        }
        return lista;
    }

    /**
     * Registra una línea de auditoría en el fichero de historial en UTF-8 sanitizando saltos de línea.
     *
     * @pre usuario != null && accion != null && detalle != null.
     * @post Añade al final de "historial.txt" una nueva línea con marca temporal, usuario, acción y detalle.
     */
    public static synchronized void registrarHistorial(String usuario, String accion, String detalle) {
        String linea = "[" + LocalDateTime.now().format(FORMATO_FECHA) + "] "
                + sanitizarLog(usuario) + " | " + sanitizarLog(accion) + " | " + sanitizarLog(detalle);

        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(FICHERO_HISTORIAL, true), StandardCharsets.UTF_8))) {
            bw.write(linea);
            bw.newLine();
        } catch (IOException e) {
            System.err.println("Error al escribir en el historial: " + e.getMessage());
        }
    }

    /**
     * Elimina saltos de línea de un texto para evitar inyección de registros falsos en el log.
     *
     * @pre true.
     * @post Devuelve el texto sin caracteres '\r' ni '\n' (o cadena vacía si era null).
     */
    private static String sanitizarLog(String texto) {
        if (texto == null) return "";
        return texto.replace("\r", " ").replace("\n", " ");
    }
}