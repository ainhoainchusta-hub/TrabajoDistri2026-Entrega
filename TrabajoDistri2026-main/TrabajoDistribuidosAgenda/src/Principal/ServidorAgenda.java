package Principal;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.*;

public class ServidorAgenda {

    public static final int PUERTO_TCP = 9090;
    public static final int PUERTO_UDP = 4446;
    public static final String CARPETA_ADJUNTOS = "adjuntos";

    private final List<Evento> agenda;
    private final Map<String, SocketAddress> suscriptoresUDP = new ConcurrentHashMap<>();
    private final Object lockAdjuntos = new Object();
    private DatagramSocket socketUDP;
    private int contadorId = 1;

    /**
     * Inicializa el servidor cargando los eventos persistidos en disco si existen
     * y abriendo el canal UDP para registro de notificaciones.
     *
     * @pre true.
     * @post La lista interna de eventos queda inicializada con "agenda_backup.xml" (respaldándolo si está corrupto),
     *       contadorId se ajusta por encima del máximo ID cargado, se asegura la carpeta de adjuntos
     *       y arranca el hilo receptor de registros UDP.
     */
    public ServidorAgenda() {
        List<Evento> cargados = new ArrayList<>();
        File backup = new File("agenda_backup.xml");
        if (backup.exists()) {
            try {
                cargados = GestorXML.cargarDesdeXML("agenda_backup.xml", true);
            } catch (Exception e) {
                System.err.println("Aviso: Error cargando agenda_backup.xml (" + e.getMessage() + ").");
                try {
                    Path corrupto = Paths.get("agenda_backup.xml.corrupt." + System.currentTimeMillis());
                    Files.copy(backup.toPath(), corrupto, StandardCopyOption.REPLACE_EXISTING);
                    System.err.println("Copia de seguridad del archivo corrupto guardada en: " + corrupto);
                } catch (IOException ioEx) {
                    System.err.println("No se pudo respaldar el backup corrupto: " + ioEx.getMessage());
                }
            }
        }
        this.agenda = cargados;

        int maxId = 0;
        for (Evento ev : this.agenda) {
            try {
                if (ev.getId().startsWith("ev")) {
                    int num = Integer.parseInt(ev.getId().substring(2));
                    if (num > maxId) maxId = num;
                }
            } catch (NumberFormatException ignored) {}
        }
        this.contadorId = maxId + 1;

        File dirAdjuntos = new File(CARPETA_ADJUNTOS);
        if (!dirAdjuntos.exists()) {
            dirAdjuntos.mkdirs();
        }

        iniciarServidorUDP();
    }

    /**
     * Punto de entrada principal del servidor TCP concurrente.
     *
     * @pre args != null.
     * @post Abre el ServerSocket en PUERTO_TCP y delega cada nueva conexión entrante
     *       a una instancia de AtenderDispositivo ejecutada en un pool de hilos dinámico.
     */
    public static void main(String[] args) {
        ServidorAgenda servidor = new ServidorAgenda();
        ExecutorService pool = Executors.newCachedThreadPool();

        try (ServerSocket serverSocket = new ServerSocket(PUERTO_TCP)) {
            System.out.println("ServidorAgenda escuchando en TCP:" + PUERTO_TCP + " | UDP:" + PUERTO_UDP);

            while (true) {
                Socket socket = serverSocket.accept();
                pool.execute(new AtenderDispositivo(socket, servidor));
            }
        } catch (IOException e) {
            System.err.println("Error en el servidor principal: " + e.getMessage());
        } finally {
            servidor.cerrar();
            pool.shutdownNow();
        }
    }

    /**
     * @pre true.
     * @post Devuelve el monitor de sincronización usado para coordinar operaciones de ficheros adjuntos.
     */
    public Object getLockAdjuntos() {
        return lockAdjuntos;
    }

    /**
     * Inicia un hilo demonio con DatagramSocket para registrar las direcciones UDP de los dispositivos.
     *
     * @pre true.
     * @post El socketUDP escucha en PUERTO_UDP y registra en suscriptoresUDP cada dispositivo que envíe "REGISTRO|...".
     */
    private void iniciarServidorUDP() {
        try {
            socketUDP = new DatagramSocket(PUERTO_UDP);
            Thread hiloUDP = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buffer = new byte[1024];
                    while (!socketUDP.isClosed()) {
                        try {
                            DatagramPacket paquete = new DatagramPacket(buffer, buffer.length);
                            socketUDP.receive(paquete);
                            String msg = new String(paquete.getData(), 0, paquete.getLength(), "UTF-8");
                            if (msg.startsWith("REGISTRO|")) {
                                String clave = msg.substring(9);
                                suscriptoresUDP.put(clave, paquete.getSocketAddress());
                            }
                        } catch (IOException ignored) {}
                    }
                }
            });
            hiloUDP.setDaemon(true);
            hiloUDP.start();
        } catch (SocketException e) {
            System.err.println("No se pudo abrir el socket UDP en puerto " + PUERTO_UDP + ": " + e.getMessage());
        }
    }

    /**
     * Elimina la suscripción UDP de un dispositivo al cerrar sesión o desconectarse.
     *
     * @pre true.
     * @post Si usuario y dispositivoId son no nulos, elimina su entrada de suscriptoresUDP.
     */
    public void desuscribirUDP(String usuario, String dispositivoId) {
        if (usuario != null && dispositivoId != null) {
            suscriptoresUDP.remove(usuario + "|" + dispositivoId);
        }
    }

    /**
     * Devuelve copias defensivas de los eventos visibles para un usuario ordenados cronológicamente.
     *
     * @pre usuario != null && !usuario.isEmpty() && vista != null && fechaRef != null && filtro != null.
     * @post Devuelve una lista nueva con copias defensivas ordenadas por fecha de inicio.
     */
    public synchronized List<Evento> listarEventos(String usuario, String vista, LocalDate fechaRef, String filtro) {
        LocalDate rangoIni;
        LocalDate rangoFin;

        if (vista.equalsIgnoreCase("DIA")) {
            rangoIni = fechaRef;
            rangoFin = fechaRef;
        } else if (vista.equalsIgnoreCase("SEMANA")) {
            rangoIni = fechaRef.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            rangoFin = fechaRef.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        } else {
            rangoIni = fechaRef.withDayOfMonth(1);
            rangoFin = fechaRef.withDayOfMonth(fechaRef.lengthOfMonth());
        }

        List<Evento> resultado = new ArrayList<>();
        for (Evento ev : agenda) {
            if (!ev.esVisiblePara(usuario)) continue;
            if (!filtro.equalsIgnoreCase("TODOS") && !ev.getTipo().equalsIgnoreCase(filtro)) continue;

            LocalDate evIni = ev.getInicio().toLocalDate();
            LocalDate evFin = ev.getFin().toLocalDate();
            if (!evFin.isBefore(rangoIni) && !evIni.isAfter(rangoFin)) {
                resultado.add(new Evento(ev));
            }
        }
        resultado.sort(Comparator.comparing(Evento::getInicio));
        return resultado;
    }

    /**
     * Busca eventos visibles para un usuario por palabra clave y rango de fechas opcional.
     *
     * @pre usuario != null && !usuario.isEmpty() && texto != null.
     * @post Devuelve copias defensivas ordenadas cronológicamente de los eventos coincidentes.
     */
    public synchronized List<Evento> buscarEventos(String usuario, String texto, LocalDate fechaIni, LocalDate fechaFin) {
        String clave = texto.trim().toLowerCase();
        List<Evento> resultado = new ArrayList<>();

        for (Evento ev : agenda) {
            if (!ev.esVisiblePara(usuario)) continue;

            boolean coincideTexto = clave.isEmpty()
                    || ev.getTitulo().toLowerCase().contains(clave)
                    || (ev.getDescripcion() != null && ev.getDescripcion().toLowerCase().contains(clave));
            if (!coincideTexto) continue;

            if (fechaIni != null && fechaFin != null) {
                LocalDate evIni = ev.getInicio().toLocalDate();
                LocalDate evFin = ev.getFin().toLocalDate();
                if (evFin.isBefore(fechaIni) || evIni.isAfter(fechaFin)) continue;
            }
            resultado.add(new Evento(ev));
        }
        resultado.sort(Comparator.comparing(Evento::getInicio));
        return resultado;
    }

    /**
     * Crea y registra un nuevo evento de forma atómica, persiste el backup XML,
     * escribe en el historial y emite una notificación push UDP a los participantes.
     *
     * @pre titulo != null && !titulo.isEmpty() && inicio != null && fin != null && !fin.isBefore(inicio) &&
     *      tipo != null && creador != null && !creador.isEmpty().
     * @post El nuevo evento queda añadido con ID único "evN" y versión 1, se persiste el XML
     *       y se notifica por UDP si es compartido.
     */
    public Evento crearEvento(String titulo, String descripcion, LocalDateTime inicio, LocalDateTime fin,
                              String tipo, String creador, String dispositivoAutor, List<String> participantesExtra) {
        Evento nuevo;
        List<String> destinatarios;
        synchronized (this) {
            String nuevoId = "ev" + (contadorId++);
            nuevo = new Evento(nuevoId, titulo, descripcion, inicio, fin, tipo.toLowerCase(), creador, 1);

            if (tipo.equalsIgnoreCase("compartido") && participantesExtra != null) {
                for (String p : participantesExtra) {
                    if (p != null && !p.trim().isEmpty()) {
                        nuevo.addParticipante(p.trim());
                    }
                }
            }
            agenda.add(nuevo);
            destinatarios = new ArrayList<>(nuevo.getParticipantes());
            persistirEstadoSeguro();
        }

        GestorXML.registrarHistorial(creador, "CREAR_EVENTO", nuevo.getId() + " (" + titulo + ")");
        if (tipo.equalsIgnoreCase("compartido")) {
            enviarNotificacionUDP(nuevo.getId(), "CREAR", creador, dispositivoAutor, destinatarios);
        }
        return new Evento(nuevo);
    }

    /**
     * Modifica un evento existente validando permisos, tipo y control optimista de versiones.
     *
     * @pre idEvento != null && usuario != null && versionEsperada >= 1 &&
     *      nuevoTitulo != null && !nuevoTitulo.isEmpty() &&
     *      nuevoInicio != null && nuevoFin != null && !nuevoFin.isBefore(nuevoInicio).
     * @post Si no existe, no tiene permiso o intenta cambiar el tipo sin ser creador, devuelve "ERROR:...".
     *       Si hay conflicto de versión, devuelve "CONFLICTO:<versionActual>".
     *       Si coincide, actualiza el evento, incrementa la versión, guarda el XML y notifica por UDP.
     */
    public String editarEvento(String idEvento, String usuario, String dispositivoAutor, int versionEsperada,
                               String nuevoTitulo, String nuevaDesc,
                               LocalDateTime nuevoInicio, LocalDateTime nuevoFin,
                               String nuevoTipo, List<String> nuevosParticipantes) {
        boolean notificar = false;
        int nuevaVersion = 0;
        Set<String> destinatarios = new HashSet<>();

        synchronized (this) {
            Evento objetivo = buscarPorIdSinLock(idEvento);
            if (objetivo == null) return "ERROR:NO_EXISTE";
            if (!objetivo.esVisiblePara(usuario)) return "ERROR:SIN_PERMISO";
            if (objetivo.getVersion() != versionEsperada) return "CONFLICTO:" + objetivo.getVersion();

            boolean eraCompartido = objetivo.getTipo().equalsIgnoreCase("compartido");
            if (!objetivo.getTipo().equalsIgnoreCase(nuevoTipo) && !objetivo.getCreador().equalsIgnoreCase(usuario)) {
                return "ERROR:SOLO_CREADOR_CAMBIA_TIPO";
            }

            destinatarios.addAll(objetivo.getParticipantes());

            objetivo.setTitulo(nuevoTitulo);
            objetivo.setDescripcion(nuevaDesc);
            objetivo.setInicio(nuevoInicio);
            objetivo.setFin(nuevoFin);
            objetivo.setTipo(nuevoTipo.toLowerCase());

            objetivo.reiniciarParticipantes();
            if (nuevoTipo.equalsIgnoreCase("compartido") && nuevosParticipantes != null) {
                for (String p : nuevosParticipantes) {
                    if (p != null && !p.trim().isEmpty()) {
                        objetivo.addParticipante(p.trim());
                    }
                }
            }
            destinatarios.addAll(objetivo.getParticipantes());

            objetivo.incrementarVersion();
            nuevaVersion = objetivo.getVersion();
            notificar = eraCompartido || objetivo.getTipo().equalsIgnoreCase("compartido");
            persistirEstadoSeguro();
        }

        GestorXML.registrarHistorial(usuario, "EDITAR_EVENTO", idEvento + " v" + nuevaVersion);
        if (notificar) {
            enviarNotificacionUDP(idEvento, "EDITAR", usuario, dispositivoAutor, destinatarios);
        }
        return "OK:" + nuevaVersion;
    }

    /**
     * Elimina un evento de la agenda y sus adjuntos en disco únicamente si el usuario es su creador.
     *
     * @pre idEvento != null && !idEvento.isEmpty() && usuario != null && !usuario.isEmpty().
     * @post Si existe y usuario es el creador, elimina el evento, borra sus adjuntos, actualiza el XML y devuelve "OK".
     */
    public String borrarEvento(String idEvento, String usuario, String dispositivoAutor) {
        boolean eraCompartido = false;
        List<String> destinatarios = new ArrayList<>();
        synchronized (this) {
            Iterator<Evento> it = agenda.iterator();
            boolean encontrado = false;
            while (it.hasNext()) {
                Evento ev = it.next();
                if (ev.getId().equals(idEvento)) {
                    if (!ev.getCreador().equalsIgnoreCase(usuario)) return "ERROR:SOLO_CREADOR_PUEDE_BORRAR";
                    eraCompartido = ev.getTipo().equalsIgnoreCase("compartido");
                    destinatarios.addAll(ev.getParticipantes());
                    it.remove();
                    persistirEstadoSeguro();
                    encontrado = true;
                    break;
                }
            }
            if (!encontrado) return "ERROR:NO_EXISTE";
        }

        GestorXML.registrarHistorial(usuario, "BORRAR_EVENTO", idEvento);
        borrarCarpetaAdjuntos(idEvento);
        if (eraCompartido) {
            enviarNotificacionUDP(idEvento, "BORRAR", usuario, dispositivoAutor, destinatarios);
        }
        return "OK";
    }

    /**
     * Registra un archivo adjunto en un evento existente y actualiza la persistencia XML.
     *
     * @pre idEvento != null && usuario != null && adjunto != null.
     * @post Si el evento existe y el usuario participa en él, añade el adjunto, incrementa la versión,
     *       actualiza el backup XML y devuelve true; false en caso contrario.
     */
    public boolean registrarAdjunto(String idEvento, String usuario, String dispositivoAutor, Evento.Adjunto adjunto) {
        boolean eraCompartido = false;
        List<String> destinatarios = new ArrayList<>();
        synchronized (this) {
            Evento ev = buscarPorIdSinLock(idEvento);
            if (ev == null || !ev.esVisiblePara(usuario)) return false;
            ev.addAdjunto(adjunto);
            ev.incrementarVersion();
            eraCompartido = ev.getTipo().equalsIgnoreCase("compartido");
            destinatarios.addAll(ev.getParticipantes());
            persistirEstadoSeguro();
        }

        GestorXML.registrarHistorial(usuario, "SUBIR_ADJUNTO",
                idEvento + " -> " + adjunto.getNombre() + " (" + adjunto.getCategoria() + ")");
        if (eraCompartido) {
            enviarNotificacionUDP(idEvento, "ADJUNTO", usuario, dispositivoAutor, destinatarios);
        }
        return true;
    }

    /**
     * Obtiene una copia defensiva de un evento por su identificador si es visible para el usuario.
     *
     * @pre idEvento != null && usuario != null.
     * @post Devuelve una copia del Evento si existe y es visible; null en caso contrario.
     */
    public synchronized Evento obtenerEvento(String idEvento, String usuario) {
        Evento ev = buscarPorIdSinLock(idEvento);
        if (ev != null && ev.esVisiblePara(usuario)) {
            return new Evento(ev);
        }
        return null;
    }

    /**
     * Exporta a una cadena XML con DTD todos los eventos visibles para un usuario concreto.
     *
     * @pre usuario != null && !usuario.isEmpty().
     * @post Devuelve un String XML bien formado y ordenado cronológicamente con todos los eventos visibles.
     */
    public synchronized String exportarXMLUsuario(String usuario) throws Exception {
        List<Evento> visibles = new ArrayList<>();
        for (Evento ev : agenda) {
            if (ev.esVisiblePara(usuario)) {
                visibles.add(new Evento(ev));
            }
        }
        visibles.sort(Comparator.comparing(Evento::getInicio));
        return GestorXML.exportarAStringXML(visibles, true);
    }

    /**
     * Envía una notificación push por UDP únicamente a los participantes del evento, evitando el eco al dispositivo autor.
     *
     * @pre idEvento != null && accion != null && autor != null.
     * @post Emite un datagrama UDP "NOTIFY|<idEvento>|<accion>|<autor>" a los suscriptores autorizados.
     */
    public void enviarNotificacionUDP(String idEvento, String accion, String autor,
                                      String dispositivoAutor, Collection<String> destinatarios) {
        if (socketUDP == null || socketUDP.isClosed() || destinatarios == null) return;
        try {
            byte[] datos = ("NOTIFY|" + idEvento + "|" + accion + "|" + autor).getBytes("UTF-8");
            String claveAutor = autor + "|" + dispositivoAutor;

            for (Map.Entry<String, SocketAddress> entry : suscriptoresUDP.entrySet()) {
                String clave = entry.getKey();
                if (clave.equalsIgnoreCase(claveAutor)) continue;

                int sep = clave.indexOf('|');
                String usuarioSuscrito = (sep >= 0) ? clave.substring(0, sep) : clave;

                boolean esDestinatario = false;
                for (String dest : destinatarios) {
                    if (dest.equalsIgnoreCase(usuarioSuscrito)) {
                        esDestinatario = true;
                        break;
                    }
                }
                if (esDestinatario) {
                    DatagramPacket paquete = new DatagramPacket(datos, datos.length, entry.getValue());
                    socketUDP.send(paquete);
                }
            }
        } catch (IOException e) {
            System.err.println("Error al emitir notificación UDP: " + e.getMessage());
        }
    }

    /**
     * Busca un evento por ID asumiendo que el hilo actual posee el monitor de this.
     *
     * @pre idEvento != null.
     * @post Devuelve el Evento con el id coincidente o null si no existe.
     */
    private Evento buscarPorIdSinLock(String idEvento) {
        for (Evento ev : agenda) {
            if (ev.getId().equals(idEvento)) return ev;
        }
        return null;
    }

    /**
     * Vuelca el estado actual de la agenda al fichero XML de backup.
     *
     * @pre El hilo actual posee el monitor de this.
     * @post El fichero "agenda_backup.xml" queda sincronizado con el contenido actual de la lista agenda.
     */
    private void persistirEstadoSeguro() {
        try {
            GestorXML.guardarBackupXML(agenda);
        } catch (Exception e) {
            System.err.println("Error guardando backup XML: " + e.getMessage());
        }
    }

    /**
     * Elimina del disco la carpeta de adjuntos asociada a un evento borrado de forma sincronizada.
     *
     * @pre idEvento != null.
     * @post Si existe la carpeta adjuntos/evento_<idEvento>, se borran sus ficheros y la propia carpeta.
     */
    private void borrarCarpetaAdjuntos(String idEvento) {
        synchronized (lockAdjuntos) {
            File carpeta = new File(CARPETA_ADJUNTOS, "evento_" + idEvento);
            if (carpeta.exists() && carpeta.isDirectory()) {
                File[] archivos = carpeta.listFiles();
                if (archivos != null) {
                    for (File f : archivos) {
                        f.delete();
                    }
                }
                carpeta.delete();
            }
        }
    }

    /**
     * Cierra de forma segura el canal de comunicación UDP del servidor si está abierto.
     *
     * @pre true.
     * @post Si socketUDP != null y no estaba cerrado, queda cerrado (socketUDP.isClosed() == true)
     *       liberando el puerto UDP asociado y finalizando el hilo receptor.
     */
    public void cerrar() {
        if (socketUDP != null && !socketUDP.isClosed()) {
            socketUDP.close();
        }
    }
}