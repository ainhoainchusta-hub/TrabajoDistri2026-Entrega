package Principal;

import java.io.*;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class AtenderDispositivo implements Runnable {

    private static final int TIMEOUT_MS = 600_000; // 10 minutos
    private static final String REGEX_NICK = "^[a-zA-Z0-9._-]{1,32}$";

    private final Socket socket;
    private final ServidorAgenda servidor;
    private DataInputStream in;
    private DataOutputStream out;
    private String usuarioActual;
    private String dispositivoId;

    /**
     * Construye el manejador de sesión para un dispositivo cliente conectado.
     *
     * @pre socket != null && !socket.isClosed() && servidor != null.
     * @post Queda inicializado el trabajador con el socket del cliente y la referencia al servidor central.
     */
    public AtenderDispositivo(Socket socket, ServidorAgenda servidor) {
        this.socket = socket;
        this.servidor = servidor;
    }

    /**
     * Bucle principal de atención al dispositivo cliente.
     *
     * @pre socket conectado y flujos disponibles.
     * @post Procesa secuencialmente los comandos recibidos desde el dispositivo hasta recibir "SALIR",
     *       agotarse el timeout o producirse el cierre de la conexión, garantizando la desuscripción UDP
     *       y el cierre limpio de flujos y socket al finalizar.
     */
    @Override
    public void run() {
        try {
            socket.setSoTimeout(TIMEOUT_MS);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            while (!Thread.currentThread().isInterrupted()) {
                String comando = in.readUTF();

                if (comando.equals("SALIR")) {
                    out.writeUTF("OK");
                    out.writeUTF("Sesión cerrada correctamente.");
                    out.flush();
                    break;
                }

                switch (comando) {
                    case "LOGIN":
                        procesarLogin();
                        break;
                    case "LISTAR":
                        procesarListar();
                        break;
                    case "BUSCAR":
                        procesarBuscar();
                        break;
                    case "CREAR_EVENTO":
                        procesarCrearEvento();
                        break;
                    case "EDITAR_EVENTO":
                        procesarEditarEvento();
                        break;
                    case "BORRAR_EVENTO":
                        procesarBorrarEvento();
                        break;
                    case "SUBIR_ADJUNTO":
                        procesarSubirAdjunto();
                        break;
                    case "DESCARGAR_ADJUNTO":
                        procesarDescargarAdjunto();
                        break;
                    case "EXPORTAR_XML":
                        procesarExportarXML();
                        break;
                    default:
                        enviarError("COMANDO_DESCONOCIDO", "Comando no reconocido: " + comando);
                        break;
                }
            }
        } catch (EOFException | SocketTimeoutException ignored) {
            // El cliente cerró la conexión o superó el tiempo de inactividad
        } catch (IOException e) {
            System.err.println("Error de comunicación con dispositivo (" + usuarioActual + "): " + e.getMessage());
        } finally {
            servidor.desuscribirUDP(usuarioActual, dispositivoId);
            try { if (out != null) out.close(); } catch (IOException ignored) {}
            try { if (in != null) in.close(); } catch (IOException ignored) {}
            try { if (!socket.isClosed()) socket.close(); } catch (IOException ignored) {}
        }
    }

    /**
     * Autentica e identifica el usuario y el dispositivo de la sesión actual validando el formato del nick.
     *
     * @pre in != null && out != null.
     * @post Si nick cumple REGEX_NICK, asigna usuarioActual y dispositivoId, registra el acceso en el historial
     *       y responde "OK". En caso contrario responde "ERROR".
     */
    private void procesarLogin() throws IOException {
        String nick = in.readUTF().trim();
        String disp = in.readUTF().trim().replace("|", "_");

        if (!nick.matches(REGEX_NICK)) {
            enviarError("LOGIN_INVALIDO", "El nick debe tener entre 1 y 32 caracteres válidos (letras, números, ., _, -).");
            return;
        }
        this.usuarioActual = nick;
        this.dispositivoId = disp.isEmpty() ? "dispositivo_generico" : disp;

        GestorXML.registrarHistorial(usuarioActual, "LOGIN", "Dispositivo: " + dispositivoId);
        out.writeUTF("OK");
        out.writeUTF("Bienvenido " + usuarioActual);
        out.flush();
    }

    /**
     * Envía al cliente los eventos visibles filtrados por vista (MES, SEMANA, DIA), fecha y tipo.
     *
     * @pre usuarioActual != null.
     * @post Responde "LISTA_EVENTOS" seguido del XML sin límite de 64 KB, o "ERROR" si falla el formato.
     */
    private void procesarListar() throws IOException {
        String vista = in.readUTF();
        String fechaRefStr = in.readUTF();
        String filtro = in.readUTF();

        if (!verificarSesion()) return;

        try {
            LocalDate fechaRef = LocalDate.parse(fechaRefStr);
            List<Evento> eventos = servidor.listarEventos(usuarioActual, vista, fechaRef, filtro);
            String xml = GestorXML.exportarAStringXML(eventos);

            out.writeUTF("LISTA_EVENTOS");
            escribirTextoLargo(xml);
            out.flush();
        } catch (Exception e) {
            enviarError("ERROR_LISTAR", "No se pudieron listar los eventos: " + e.getMessage());
        }
    }

    /**
     * Busca eventos por palabra clave y rango opcional de fechas.
     *
     * @pre usuarioActual != null.
     * @post Responde "LISTA_EVENTOS" seguido del XML con los eventos coincidentes, o "ERROR" si hay fallo.
     */
    private void procesarBuscar() throws IOException {
        String texto = in.readUTF();
        String fechaIniStr = in.readUTF();
        String fechaFinStr = in.readUTF();

        if (!verificarSesion()) return;

        try {
            LocalDate fIni = fechaIniStr.isEmpty() ? null : LocalDate.parse(fechaIniStr);
            LocalDate fFin = fechaFinStr.isEmpty() ? null : LocalDate.parse(fechaFinStr);
            List<Evento> eventos = servidor.buscarEventos(usuarioActual, texto, fIni, fFin);
            String xml = GestorXML.exportarAStringXML(eventos);

            out.writeUTF("LISTA_EVENTOS");
            escribirTextoLargo(xml);
            out.flush();
        } catch (Exception e) {
            enviarError("ERROR_BUSCAR", "Error en búsqueda: " + e.getMessage());
        }
    }

    /**
     * Crea un nuevo evento individual o compartido validando título, tipo y fechas.
     *
     * @pre usuarioActual != null.
     * @post Crea el evento en el servidor y responde "OK" con el ID asignado, o "ERROR" si los datos son inválidos.
     */
    private void procesarCrearEvento() throws IOException {
        String titulo = in.readUTF();
        String descripcion = in.readUTF();
        String inicioStr = in.readUTF();
        String finStr = in.readUTF();
        String tipo = in.readUTF();
        String participantesCSV = in.readUTF();

        if (!verificarSesion()) return;

        if (titulo == null || titulo.trim().isEmpty()) {
            enviarError("TITULO_VACIO", "El título del evento no puede estar vacío.");
            return;
        }
        if (!esTipoValido(tipo)) {
            enviarError("TIPO_INVALIDO", "El tipo debe ser 'individual' o 'compartido'.");
            return;
        }

        try {
            LocalDateTime inicio = LocalDateTime.parse(inicioStr);
            LocalDateTime fin = LocalDateTime.parse(finStr);
            if (fin.isBefore(inicio)) {
                enviarError("FECHAS_INVALIDAS", "La fecha/hora de fin no puede ser anterior al inicio.");
                return;
            }

            List<String> extra = parsearParticipantes(participantesCSV);
            Evento creado = servidor.crearEvento(titulo.trim(), descripcion, inicio, fin,
                    tipo, usuarioActual, dispositivoId, extra);

            out.writeUTF("OK");
            out.writeUTF(creado.getId());
            out.flush();
        } catch (Exception e) {
            enviarError("ERROR_CREAR", "Datos de evento inválidos: " + e.getMessage());
        }
    }

    /**
     * Modifica un evento existente aplicando validación de datos y control optimista de versiones.
     *
     * @pre usuarioActual != null.
     * @post Si la versión coincide, actualiza el evento y responde "OK" con la nueva versión.
     *       Si hay conflicto de versión, responde "CONFLICTO" junto con la versión actual y el XML del evento.
     *       Si no existe, no hay permiso o los datos son inválidos, responde "ERROR".
     */
    private void procesarEditarEvento() throws IOException {
        String idEvento = in.readUTF();
        int versionEsperada = in.readInt();
        String nuevoTitulo = in.readUTF();
        String nuevaDesc = in.readUTF();
        String inicioStr = in.readUTF();
        String finStr = in.readUTF();
        String nuevoTipo = in.readUTF();
        String participantesCSV = in.readUTF();

        if (!verificarSesion()) return;

        if (nuevoTitulo == null || nuevoTitulo.trim().isEmpty()) {
            enviarError("TITULO_VACIO", "El título del evento no puede estar vacío.");
            return;
        }
        if (!esTipoValido(nuevoTipo)) {
            enviarError("TIPO_INVALIDO", "El tipo debe ser 'individual' o 'compartido'.");
            return;
        }

        try {
            LocalDateTime inicio = LocalDateTime.parse(inicioStr);
            LocalDateTime fin = LocalDateTime.parse(finStr);
            if (fin.isBefore(inicio)) {
                enviarError("FECHAS_INVALIDAS", "La fecha/hora de fin no puede ser anterior al inicio.");
                return;
            }

            List<String> extra = parsearParticipantes(participantesCSV);
            String res = servidor.editarEvento(idEvento, usuarioActual, dispositivoId, versionEsperada,
                    nuevoTitulo.trim(), nuevaDesc, inicio, fin, nuevoTipo, extra);

            if (res.startsWith("OK:")) {
                out.writeUTF("OK");
                out.writeUTF(res.substring(3));
                out.flush();
            } else if (res.startsWith("CONFLICTO:")) {
                int versionActual = Integer.parseInt(res.substring(10));
                Evento actual = servidor.obtenerEvento(idEvento, usuarioActual);
                String xmlActual = (actual != null)
                        ? GestorXML.exportarAStringXML(Collections.singletonList(actual))
                        : "";
                out.writeUTF("CONFLICTO");
                out.writeInt(versionActual);
                escribirTextoLargo(xmlActual);
                out.flush();
            } else {
                enviarError("ERROR_EDITAR", res);
            }
        } catch (Exception e) {
            enviarError("ERROR_EDITAR", "Error al editar el evento: " + e.getMessage());
        }
    }

    /**
     * Elimina un evento de la agenda si el usuario es su creador.
     *
     * @pre usuarioActual != null.
     * @post Responde "OK" si se eliminó el evento, o "ERROR" si no existe o no tiene permisos.
     */
    private void procesarBorrarEvento() throws IOException {
        String idEvento = in.readUTF();
        if (!verificarSesion()) return;

        String res = servidor.borrarEvento(idEvento, usuarioActual, dispositivoId);
        if (res.equals("OK")) {
            out.writeUTF("OK");
            out.writeUTF("Evento " + idEvento + " eliminado.");
            out.flush();
        } else {
            enviarError("ERROR_BORRAR", res);
        }
    }

    /**
     * Recibe un archivo binario adjunto (foto, fichero o vídeo) por bloques y lo asocia al evento.
     *
     * @pre usuarioActual != null.
     * @post Si los parámetros son válidos y el evento es accesible, guarda el fichero en
     *       "adjuntos/evento_<id>/<nombre>" eliminando parciales si falla la red, registra el adjunto y responde "OK".
     *       Si se rechaza, drena los bytes entrantes para mantener sincronizado el stream y responde "ERROR".
     */
    private void procesarSubirAdjunto() throws IOException {
        String idEvento = in.readUTF();
        String categoria = in.readUTF();
        String nombreArchivo = new File(in.readUTF()).getName();
        long tamano = in.readLong();

        if (!verificarSesion()) {
            descartarBytes(Math.max(0, tamano));
            return;
        }
        if (tamano < 0) {
            enviarError("TAMANO_INVALIDO", "El tamaño del archivo no puede ser negativo.");
            return;
        }
        if (!esCategoriaValida(categoria)) {
            descartarBytes(tamano);
            enviarError("CATEGORIA_INVALIDA", "Categoría no válida. Debe ser 'foto', 'fichero' o 'video'.");
            return;
        }
        if (servidor.obtenerEvento(idEvento, usuarioActual) == null) {
            descartarBytes(tamano);
            enviarError("SIN_PERMISO", "El evento no existe o no tienes acceso para adjuntar archivos.");
            return;
        }

        File carpetaEvento = new File(ServidorAgenda.CARPETA_ADJUNTOS, "evento_" + idEvento);
        File destino = new File(carpetaEvento, nombreArchivo);

        synchronized (servidor.getLockAdjuntos()) {
            if (!carpetaEvento.exists()) {
                carpetaEvento.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(destino)) {
                byte[] buffer = new byte[8192];
                long restantes = tamano;
                while (restantes > 0) {
                    int leidos = in.read(buffer, 0, (int) Math.min(buffer.length, restantes));
                    if (leidos == -1) {
                        throw new EOFException("Fin de stream inesperado durante la subida del adjunto.");
                    }
                    fos.write(buffer, 0, leidos);
                    restantes -= leidos;
                }
            } catch (IOException e) {
                destino.delete();
                throw e;
            }
        }

        Evento.Adjunto adj = new Evento.Adjunto(nombreArchivo, categoria.toLowerCase(), tamano);
        boolean ok = servidor.registrarAdjunto(idEvento, usuarioActual, dispositivoId, adj);
        if (ok) {
            out.writeUTF("OK");
            out.writeUTF("Adjunto '" + nombreArchivo + "' guardado correctamente.");
            out.flush();
        } else {
            enviarError("ERROR_ADJUNTO", "No se pudo registrar el adjunto en el evento.");
        }
    }

    /**
     * Envía un archivo adjunto al cliente soportando descarga completa o parcial por rango de bytes
     * mediante RandomAccessFile de forma sincronizada con borrados concurrentes.
     *
     * @pre usuarioActual != null.
     * @post Si el evento es accesible y el archivo existe, envía "FICHERO", su nombre, la longitud del tramo
     *       y los bytes correspondientes. En caso contrario responde "ERROR".
     */
    private void procesarDescargarAdjunto() throws IOException {
        String idEvento = in.readUTF();
        String nombreArchivo = new File(in.readUTF()).getName();
        long offsetInicio = in.readLong();
        long offsetFin = in.readLong();

        if (!verificarSesion()) return;

        if (servidor.obtenerEvento(idEvento, usuarioActual) == null) {
            enviarError("SIN_PERMISO", "No tienes permiso para acceder a este evento.");
            return;
        }

        synchronized (servidor.getLockAdjuntos()) {
            File carpetaEvento = new File(ServidorAgenda.CARPETA_ADJUNTOS, "evento_" + idEvento);
            File archivo = new File(carpetaEvento, nombreArchivo);
            if (!archivo.exists() || !archivo.isFile()) {
                enviarError("NO_EXISTE", "El fichero '" + nombreArchivo + "' no existe en el servidor.");
                return;
            }

            long tamanoTotal = archivo.length();
            long inicioReal = Math.max(0, offsetInicio);
            long finReal = (offsetFin < 0 || offsetFin >= tamanoTotal) ? tamanoTotal - 1 : offsetFin;

            if (tamanoTotal == 0) {
                out.writeUTF("FICHERO");
                out.writeUTF(nombreArchivo);
                out.writeLong(0);
                out.flush();
                return;
            }

            if (inicioReal > finReal) {
                enviarError("RANGO_INVALIDO", "El offset inicial supera al final o al tamaño del fichero.");
                return;
            }

            long bytesAEnviar = (finReal - inicioReal) + 1;
            out.writeUTF("FICHERO");
            out.writeUTF(nombreArchivo);
            out.writeLong(bytesAEnviar);

            try (RandomAccessFile raf = new RandomAccessFile(archivo, "r")) {
                raf.seek(inicioReal);
                byte[] buffer = new byte[8192];
                long restantes = bytesAEnviar;
                while (restantes > 0) {
                    int leidos = raf.read(buffer, 0, (int) Math.min(buffer.length, restantes));
                    if (leidos == -1) break;
                    out.write(buffer, 0, leidos);
                    restantes -= leidos;
                }
            }
            out.flush();
        }
    }

    /**
     * Genera y envía al cliente una copia XML de todos sus eventos visibles para backup o caché offline.
     *
     * @pre usuarioActual != null.
     * @post Envía "FICHERO" con el nombre "agenda_local_<usuario>.xml", su tamaño en bytes y su contenido UTF-8.
     */
    private void procesarExportarXML() throws IOException {
        if (!verificarSesion()) return;

        try {
            String xml = servidor.exportarXMLUsuario(usuarioActual);
            byte[] datos = xml.getBytes(StandardCharsets.UTF_8);

            out.writeUTF("FICHERO");
            out.writeUTF("agenda_local_" + usuarioActual + ".xml");
            out.writeLong(datos.length);
            out.write(datos);
            out.flush();
        } catch (Exception e) {
            enviarError("ERROR_EXPORTAR", "No se pudo exportar la copia XML: " + e.getMessage());
        }
    }

    /**
     * Comprueba si el usuario ha completado el LOGIN en esta sesión.
     *
     * @pre out != null.
     * @post Devuelve true si usuarioActual != null; en caso contrario envía un ERROR al cliente y devuelve false.
     */
    private boolean verificarSesion() throws IOException {
        if (usuarioActual == null || usuarioActual.isEmpty()) {
            enviarError("NO_AUTENTICADO", "Debe iniciar sesión con LOGIN antes de operar.");
            return false;
        }
        return true;
    }

    /**
     * @pre true.
     * @post Devuelve true si tipo es "individual" o "compartido" (ignorando mayúsculas).
     */
    private boolean esTipoValido(String tipo) {
        return tipo != null && (tipo.equalsIgnoreCase("individual") || tipo.equalsIgnoreCase("compartido"));
    }

    /**
     * @pre true.
     * @post Devuelve true si cat es "foto", "fichero" o "video" (ignorando mayúsculas).
     */
    private boolean esCategoriaValida(String cat) {
        return cat != null && (cat.equalsIgnoreCase("foto") || cat.equalsIgnoreCase("fichero") || cat.equalsIgnoreCase("video"));
    }

    /**
     * Envía un mensaje de error estructurado al cliente.
     *
     * @pre out != null && codigo != null && detalle != null.
     * @post Escribe "ERROR", codigo y detalle en el flujo de salida y vacía el buffer.
     */
    private void enviarError(String codigo, String detalle) throws IOException {
        out.writeUTF("ERROR");
        out.writeUTF(codigo);
        out.writeUTF(detalle);
        out.flush();
    }

    /**
     * Envía una cadena de texto de longitud arbitraria en UTF-8 sin el límite de 64 KB de writeUTF.
     *
     * @pre out != null && texto != null.
     * @post Escribe la longitud en bytes (int) seguida de los bytes UTF-8 del texto.
     */
    private void escribirTextoLargo(String texto) throws IOException {
        byte[] bytes = texto.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    /**
     * Convierte una cadena separada por comas en una lista limpia de nombres de participantes.
     *
     * @pre csv != null.
     * @post Devuelve una lista con los nombres no vacíos extraídos de csv.
     */
    private List<String> parsearParticipantes(String csv) {
        List<String> lista = new ArrayList<>();
        if (csv != null && !csv.trim().isEmpty()) {
            String[] partes = csv.split(",");
            for (String p : partes) {
                if (!p.trim().isEmpty()) {
                    lista.add(p.trim());
                }
            }
        }
        return lista;
    }

    /**
     * Descarta una cantidad exacta de bytes del flujo de entrada para mantener el protocolo sincronizado.
     *
     * @pre in != null && cantidad >= 0.
     * @post Se han consumido y descartado cantidad bytes del DataInputStream (o hasta EOF).
     */
    private void descartarBytes(long cantidad) throws IOException {
        byte[] basura = new byte[8192];
        long restantes = cantidad;
        while (restantes > 0) {
            int leidos = in.read(basura, 0, (int) Math.min(basura.length, restantes));
            if (leidos == -1) break;
            restantes -= leidos;
        }
    }
}