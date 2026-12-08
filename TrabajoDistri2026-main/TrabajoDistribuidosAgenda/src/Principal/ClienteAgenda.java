package Principal;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class ClienteAgenda {

    private static final int TIMEOUT_MS = 60_000; // 60 segundos
    private static final int MAX_TEXTO_BYTES = 16 * 1024 * 1024; // 16 MB

    /**
     * Interfaz de escucha para notificaciones push recibidas por UDP.
     */
    public interface NotificacionListener {
        void alRecibir(String mensaje);
    }

    private final String host;
    private final int puertoTcp;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;

    private String usuario;
    private String dispositivoId;
    private boolean conectado = false;

    private DatagramSocket udpSocket;
    private Thread hiloUDP;
    private NotificacionListener onNotificacionPush;

    /**
     * Construye el gestor de red del cliente apuntando al servidor indicado.
     *
     * @pre host != null && !host.isEmpty() && puertoTcp > 0 && puertoTcp <= 65535.
     * @post Inicializa la configuración de conexión del cliente en estado desconectado.
     */
    public ClienteAgenda(String host, int puertoTcp) {
        this.host = host;
        this.puertoTcp = puertoTcp;
    }

    /**
     * Registra un listener que será invocado al recibir una notificación push UDP desde el servidor.
     *
     * @pre listener != null.
     * @post Almacena el listener para avisar a la interfaz cuando cambie un evento compartido.
     */
    public void setOnNotificacionPush(NotificacionListener listener) {
        this.onNotificacionPush = listener;
    }

    /**
     * Establece la conexión TCP con timeout, autentica al usuario, arranca la escucha UDP
     * y actualiza la caché XML local.
     *
     * @pre nick != null && !nick.trim().isEmpty() && dispositivoId != null.
     * @post Si el servidor responde "OK", marca conectado = true, inicia el hilo demonio UDP,
     *       actualiza la caché offline y devuelve true. Si falla el login o la red, cierra recursos
     *       y devuelve false.
     */
    public synchronized boolean conectarYLogin(String nick, String dispositivoId) {
        desconectar();
        this.usuario = nick.trim();
        String dispLimpio = dispositivoId.trim().replace("|", "_");
        this.dispositivoId = dispLimpio.isEmpty() ? "PC" : dispLimpio;

        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, puertoTcp), 10_000);
            socket.setSoTimeout(TIMEOUT_MS);

            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            out.writeUTF("LOGIN");
            out.writeUTF(this.usuario);
            out.writeUTF(this.dispositivoId);
            out.flush();

            String estado = in.readUTF();
            if ("OK".equals(estado)) {
                in.readUTF();
                conectado = true;
                iniciarEscuchaUDP();
                exportarCopiaXMLLocal();
                return true;
            } else if ("ERROR".equals(estado)) {
                in.readUTF();
                String detalle = in.readUTF();
                System.err.println("Error de login: " + detalle);
            }
        } catch (IOException e) {
            System.err.println("No se pudo conectar al servidor (" + e.getMessage() + "). Modo sin conexión disponible.");
        }
        desconectar();
        return false;
    }

    /**
     * Solicita al servidor los eventos visibles según vista, fecha de referencia y filtro.
     * Si no hay conexión, recurre a la caché XML local aplicando vista, fecha y filtro.
     *
     * @pre vista != null && fechaRef != null && filtro != null.
     * @post Devuelve la lista ordenada de eventos obtenida del servidor o de la caché XML local filtrada.
     */
    public synchronized List<Evento> listarEventos(String vista, LocalDate fechaRef, String filtro) {
        if (!conectado) {
            return filtrarOffline(cargarDesdeCacheOffline(), vista, fechaRef, filtro);
        }
        try {
            out.writeUTF("LISTAR");
            out.writeUTF(vista);
            out.writeUTF(fechaRef.toString());
            out.writeUTF(filtro);
            out.flush();

            String respuesta = in.readUTF();
            if ("LISTA_EVENTOS".equals(respuesta)) {
                String xml = leerTextoLargo();
                return GestorXML.cargarDesdeStringXML(xml);
            } else if ("ERROR".equals(respuesta)) {
                in.readUTF();
                System.err.println("Error al listar: " + in.readUTF());
            }
        } catch (Exception e) {
            System.err.println("Error de red al listar eventos: " + e.getMessage());
            desconectar();
            return filtrarOffline(cargarDesdeCacheOffline(), vista, fechaRef, filtro);
        }
        return new ArrayList<>();
    }

    /**
     * Busca eventos por palabra clave y rango de fechas opcional en el servidor o en la caché offline.
     *
     * @pre texto != null.
     * @post Devuelve la lista ordenada de eventos coincidentes del servidor o de la caché XML local.
     */
    public synchronized List<Evento> buscarEventos(String texto, LocalDate fechaIni, LocalDate fechaFin) {
        if (!conectado) {
            return buscarOffline(cargarDesdeCacheOffline(), texto, fechaIni, fechaFin);
        }
        try {
            out.writeUTF("BUSCAR");
            out.writeUTF(texto);
            out.writeUTF(fechaIni != null ? fechaIni.toString() : "");
            out.writeUTF(fechaFin != null ? fechaFin.toString() : "");
            out.flush();

            String respuesta = in.readUTF();
            if ("LISTA_EVENTOS".equals(respuesta)) {
                String xml = leerTextoLargo();
                return GestorXML.cargarDesdeStringXML(xml);
            } else if ("ERROR".equals(respuesta)) {
                in.readUTF();
                System.err.println("Error en búsqueda: " + in.readUTF());
            }
        } catch (Exception e) {
            System.err.println("Error al buscar eventos: " + e.getMessage());
            desconectar();
            return buscarOffline(cargarDesdeCacheOffline(), texto, fechaIni, fechaFin);
        }
        return new ArrayList<>();
    }

    /**
     * Envía una petición para crear un nuevo evento individual o compartido.
     *
     * @pre titulo != null && !titulo.isEmpty() && inicio != null && fin != null &&
     *      !fin.isBefore(inicio) && tipo != null.
     * @post Devuelve el ID asignado por el servidor si la creación tuvo éxito y actualiza la caché local,
     *       o "ERROR:..." si falló.
     */
    public synchronized String crearEvento(String titulo, String descripcion,
                                           LocalDateTime inicio, LocalDateTime fin,
                                           String tipo, String participantesCSV) {
        if (!conectado) return "ERROR:SIN_CONEXION";
        try {
            out.writeUTF("CREAR_EVENTO");
            out.writeUTF(titulo);
            out.writeUTF(descripcion != null ? descripcion : "");
            out.writeUTF(inicio.toString());
            out.writeUTF(fin.toString());
            out.writeUTF(tipo);
            out.writeUTF(participantesCSV != null ? participantesCSV : "");
            out.flush();

            String respuesta = in.readUTF();
            if ("OK".equals(respuesta)) {
                String idCreado = in.readUTF();
                exportarCopiaXMLLocal();
                return idCreado;
            } else {
                in.readUTF();
                return "ERROR:" + in.readUTF();
            }
        } catch (IOException e) {
            desconectar();
            return "ERROR:" + e.getMessage();
        }
    }

    /**
     * Solicita la edición de un evento existente enviando su número de versión actual para control de conflictos.
     *
     * @pre idEvento != null && versionEsperada >= 1 && nuevoTitulo != null &&
     *      nuevoInicio != null && nuevoFin != null && !nuevoFin.isBefore(nuevoInicio).
     * @post Devuelve "OK:<nuevaVersion>", "CONFLICTO:<versionActual>" o "ERROR:<detalle>".
     */
    public synchronized String editarEvento(String idEvento, int versionEsperada,
                                            String nuevoTitulo, String nuevaDesc,
                                            LocalDateTime nuevoInicio, LocalDateTime nuevoFin,
                                            String nuevoTipo, String participantesCSV) {
        if (!conectado) return "ERROR:SIN_CONEXION";
        try {
            out.writeUTF("EDITAR_EVENTO");
            out.writeUTF(idEvento);
            out.writeInt(versionEsperada);
            out.writeUTF(nuevoTitulo);
            out.writeUTF(nuevaDesc != null ? nuevaDesc : "");
            out.writeUTF(nuevoInicio.toString());
            out.writeUTF(nuevoFin.toString());
            out.writeUTF(nuevoTipo);
            out.writeUTF(participantesCSV != null ? participantesCSV : "");
            out.flush();

            String respuesta = in.readUTF();
            if ("OK".equals(respuesta)) {
                String nuevaVer = in.readUTF();
                exportarCopiaXMLLocal();
                return "OK:" + nuevaVer;
            } else if ("CONFLICTO".equals(respuesta)) {
                int verServidor = in.readInt();
                leerTextoLargo();
                return "CONFLICTO:" + verServidor;
            } else {
                in.readUTF();
                return "ERROR:" + in.readUTF();
            }
        } catch (IOException e) {
            desconectar();
            return "ERROR:" + e.getMessage();
        }
    }

    /**
     * Solicita la eliminación de un evento en el servidor.
     *
     * @pre idEvento != null && !idEvento.isEmpty().
     * @post Devuelve "OK" si fue eliminado y actualiza la caché local, o "ERROR:<detalle>" si hubo algún impedimento.
     */
    public synchronized String borrarEvento(String idEvento) {
        if (!conectado) return "ERROR:SIN_CONEXION";
        try {
            out.writeUTF("BORRAR_EVENTO");
            out.writeUTF(idEvento);
            out.flush();

            String respuesta = in.readUTF();
            if ("OK".equals(respuesta)) {
                in.readUTF();
                exportarCopiaXMLLocal();
                return "OK";
            } else {
                in.readUTF();
                return "ERROR:" + in.readUTF();
            }
        } catch (IOException e) {
            desconectar();
            return "ERROR:" + e.getMessage();
        }
    }

    /**
     * Sube un archivo multimedia (foto, fichero o vídeo) a un evento concreto verificando su existencia.
     *
     * @pre idEvento != null && categoria != null && ficheroLocal != null.
     * @post Si el fichero no existe en local, devuelve "ERROR:..." sin transmitir nada.
     *       Si existe, envía sus bytes en bloques binarios y devuelve el resultado del servidor.
     */
    public synchronized String subirAdjunto(String idEvento, String categoria, File ficheroLocal) {
        if (!conectado) return "ERROR:SIN_CONEXION";
        if (!ficheroLocal.exists() || !ficheroLocal.isFile()) {
            return "ERROR:El fichero local '" + ficheroLocal.getName() + "' no existe.";
        }

        try {
            out.writeUTF("SUBIR_ADJUNTO");
            out.writeUTF(idEvento);
            out.writeUTF(categoria);
            out.writeUTF(ficheroLocal.getName());
            out.writeLong(ficheroLocal.length());

            try (FileInputStream fis = new FileInputStream(ficheroLocal)) {
                byte[] buffer = new byte[8192];
                int leidos;
                while ((leidos = fis.read(buffer)) != -1) {
                    out.write(buffer, 0, leidos);
                }
            }
            out.flush();

            String respuesta = in.readUTF();
            if ("OK".equals(respuesta)) {
                String msg = in.readUTF();
                exportarCopiaXMLLocal();
                return "OK:" + msg;
            } else {
                in.readUTF();
                return "ERROR:" + in.readUTF();
            }
        } catch (IOException e) {
            desconectar();
            return "ERROR:" + e.getMessage();
        }
    }

    /**
     * Descarga un adjunto del servidor completo o por rango de bytes (reanudable con RandomAccessFile).
     *
     * @pre idEvento != null && nombreArchivo != null && carpetaDestino != null && offsetInicio >= 0.
     * @post Si el servidor envía "FICHERO", escribe los bytes recibidos en carpetaDestino/nombreArchivo
     *       truncando sobrantes en descargas completas y devuelve "OK:<ruta>". Si se trunca o falla, devuelve "ERROR:...".
     */
    public synchronized String descargarAdjunto(String idEvento, String nombreArchivo,
                                                File carpetaDestino, long offsetInicio, long offsetFin) {
        if (!conectado) return "ERROR:SIN_CONEXION";
        if (!carpetaDestino.exists()) {
            carpetaDestino.mkdirs();
        }

        try {
            out.writeUTF("DESCARGAR_ADJUNTO");
            out.writeUTF(idEvento);
            out.writeUTF(nombreArchivo);
            out.writeLong(offsetInicio);
            out.writeLong(offsetFin);
            out.flush();

            String respuesta = in.readUTF();
            if ("FICHERO".equals(respuesta)) {
                String nombreReal = new File(in.readUTF()).getName();
                long tamano = in.readLong();
                File destino = new File(carpetaDestino, nombreReal);

                try (RandomAccessFile raf = new RandomAccessFile(destino, "rw")) {
                    raf.seek(offsetInicio);
                    byte[] buffer = new byte[8192];
                    long restantes = tamano;
                    while (restantes > 0) {
                        int leidos = in.read(buffer, 0, (int) Math.min(buffer.length, restantes));
                        if (leidos == -1) {
                            throw new EOFException("Conexión interrumpida antes de completar la descarga.");
                        }
                        raf.write(buffer, 0, leidos);
                        restantes -= leidos;
                    }
                    if (offsetInicio == 0 && offsetFin < 0) {
                        raf.setLength(tamano);
                    }
                }
                return "OK:" + destino.getAbsolutePath();
            } else {
                in.readUTF();
                return "ERROR:" + in.readUTF();
            }
        } catch (IOException e) {
            desconectar();
            return "ERROR:" + e.getMessage();
        }
    }

    /**
     * Descarga y guarda en disco una copia XML completa de la agenda del usuario sanitizando el nombre de fichero.
     *
     * @pre usuario != null && !usuario.isEmpty().
     * @post Guarda el fichero "agenda_local_<usuario>.xml" en el directorio actual y devuelve true; false si falla.
     */
    public synchronized boolean exportarCopiaXMLLocal() {
        if (!conectado) return false;
        try {
            out.writeUTF("EXPORTAR_XML");
            out.flush();

            String respuesta = in.readUTF();
            if ("FICHERO".equals(respuesta)) {
                String nombreSeguro = new File(in.readUTF()).getName();
                long tamano = in.readLong();
                File destino = new File(nombreSeguro);

                try (FileOutputStream fos = new FileOutputStream(destino)) {
                    byte[] buffer = new byte[8192];
                    long restantes = tamano;
                    while (restantes > 0) {
                        int leidos = in.read(buffer, 0, (int) Math.min(buffer.length, restantes));
                        if (leidos == -1) {
                            throw new EOFException("Conexión interrumpida antes de completar la exportación XML.");
                        }
                        fos.write(buffer, 0, leidos);
                        restantes -= leidos;
                    }
                }
                return true;
            } else if ("ERROR".equals(respuesta)) {
                in.readUTF();
                in.readUTF();
            }
        } catch (IOException e) {
            System.err.println("Error exportando XML local: " + e.getMessage());
            desconectar();
        }
        return false;
    }

    /**
     * Carga la agenda desde el último fichero XML guardado localmente para el modo consulta sin conexión.
     *
     * @pre usuario != null.
     * @post Devuelve la lista de eventos leída de "agenda_local_<usuario>.xml" (validando DTD si agenda.dtd
     *       está presente en local), o una lista vacía si no existe o falla la lectura.
     */
    public List<Evento> cargarDesdeCacheOffline() {
        try {
            boolean dtdDisponible = new File("agenda.dtd").exists();
            return GestorXML.cargarDesdeXML("agenda_local_" + usuario + ".xml", dtdDisponible);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /**
     * Filtra y ordena eventos en modo offline respetando vista (DIA, SEMANA, MES), fechaRef y filtro de tipo.
     *
     * @pre lista != null && fechaRef != null.
     * @post Devuelve los eventos que cumplen los criterios de fecha y tipo ordenados por inicio.
     */
    private List<Evento> filtrarOffline(List<Evento> lista, String vista, LocalDate fechaRef, String filtro) {
        LocalDate rangoIni;
        LocalDate rangoFin;

        if ("DIA".equalsIgnoreCase(vista)) {
            rangoIni = fechaRef;
            rangoFin = fechaRef;
        } else if ("SEMANA".equalsIgnoreCase(vista)) {
            rangoIni = fechaRef.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            rangoFin = fechaRef.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        } else {
            rangoIni = fechaRef.withDayOfMonth(1);
            rangoFin = fechaRef.withDayOfMonth(fechaRef.lengthOfMonth());
        }

        List<Evento> filtrada = new ArrayList<>();
        for (Evento ev : lista) {
            if (filtro != null && !filtro.equalsIgnoreCase("TODOS") && !ev.getTipo().equalsIgnoreCase(filtro)) {
                continue;
            }
            LocalDate evIni = ev.getInicio().toLocalDate();
            LocalDate evFin = ev.getFin().toLocalDate();
            if (!evFin.isBefore(rangoIni) && !evIni.isAfter(rangoFin)) {
                filtrada.add(ev);
            }
        }
        filtrada.sort(Comparator.comparing(Evento::getInicio));
        return filtrada;
    }

    /**
     * Busca eventos por palabra clave y rango de fechas sobre la caché local en modo offline.
     *
     * @pre lista != null && texto != null.
     * @post Devuelve la lista ordenada de eventos coincidentes.
     */
    private List<Evento> buscarOffline(List<Evento> lista, String texto, LocalDate fechaIni, LocalDate fechaFin) {
        String clave = texto.trim().toLowerCase();
        List<Evento> resultado = new ArrayList<>();
        for (Evento ev : lista) {
            boolean coincideTexto = clave.isEmpty()
                    || ev.getTitulo().toLowerCase().contains(clave)
                    || (ev.getDescripcion() != null && ev.getDescripcion().toLowerCase().contains(clave));
            if (!coincideTexto) continue;

            if (fechaIni != null && fechaFin != null) {
                LocalDate evIni = ev.getInicio().toLocalDate();
                LocalDate evFin = ev.getFin().toLocalDate();
                if (evFin.isBefore(fechaIni) || evIni.isAfter(fechaFin)) continue;
            }
            resultado.add(ev);
        }
        resultado.sort(Comparator.comparing(Evento::getInicio));
        return resultado;
    }

    /**
     * Lee una cadena de texto de longitud arbitraria en UTF-8 validando límites de memoria.
     *
     * @pre in != null.
     * @post Devuelve el String reconstruido si 0 <= len <= MAX_TEXTO_BYTES; en caso contrario lanza IOException.
     */
    private String leerTextoLargo() throws IOException {
        int len = in.readInt();
        if (len < 0 || len > MAX_TEXTO_BYTES) {
            throw new IOException("Longitud de respuesta inválida: " + len);
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * Cierra la sesión TCP, sus flujos y el socket UDP de forma limpia.
     *
     * @pre true.
     * @post Envía "SALIR" si estaba conectado, cierra flujos, socket y udpSocket y establece conectado = false.
     */
    public synchronized void desconectar() {
        if (conectado) {
            try {
                if (out != null) {
                    out.writeUTF("SALIR");
                    out.flush();
                }
            } catch (IOException ignored) {}
        }
        conectado = false;
        try { if (out != null) out.close(); } catch (IOException ignored) {}
        try { if (in != null) in.close(); } catch (IOException ignored) {}
        try { if (socket != null && !socket.isClosed()) socket.close(); } catch (IOException ignored) {}
        try { if (udpSocket != null && !udpSocket.isClosed()) udpSocket.close(); } catch (Exception ignored) {}
    }

    /**
     * @pre true.
     * @post Devuelve true si el cliente mantiene una sesión activa con el servidor; false en modo offline.
     */
    public boolean isConectado() {
        return conectado;
    }

    /**
     * @pre true.
     * @post Devuelve el nick del usuario autenticado en este dispositivo.
     */
    public String getUsuario() {
        return usuario;
    }

    /**
     * Abre un DatagramSocket, se registra en el servidor UDP y escucha notificaciones en un hilo Runnable.
     *
     * @pre true.
     * @post Instancia udpSocket y arranca hiloUDP que envía "REGISTRO|<usuario>|<dispositivoId>"
     *       al servidor y queda escuchando avisos UDP.
     */
    private void iniciarEscuchaUDP() {
        try {
            udpSocket = new DatagramSocket();
            hiloUDP = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] reg = ("REGISTRO|" + usuario + "|" + dispositivoId).getBytes("UTF-8");
                        InetAddress dirServidor = InetAddress.getByName(host);
                        DatagramPacket paqueteReg = new DatagramPacket(reg, reg.length, dirServidor, ServidorAgenda.PUERTO_UDP);
                        udpSocket.send(paqueteReg);

                        byte[] buffer = new byte[1024];
                        while (conectado && !udpSocket.isClosed()) {
                            DatagramPacket paquete = new DatagramPacket(buffer, buffer.length);
                            udpSocket.receive(paquete);
                            String msg = new String(paquete.getData(), 0, paquete.getLength(), "UTF-8");

                            if (onNotificacionPush != null) {
                                onNotificacionPush.alRecibir(msg);
                            }
                        }
                    } catch (IOException ignored) {
                        // Socket cerrado al desconectar
                    }
                }
            });
            hiloUDP.setDaemon(true);
            hiloUDP.start();
        } catch (SocketException e) {
            System.err.println("No se pudo iniciar el socket UDP local: " + e.getMessage());
        }
    }
}