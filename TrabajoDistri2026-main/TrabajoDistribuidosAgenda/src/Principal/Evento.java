package Principal;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Evento {

    /**
     * Representa un archivo adjunto (foto, fichero o vídeo) asociado a un evento.
     */
    public static class Adjunto {
        private String nombre;
        private String categoria; // "foto", "fichero" o "video"
        private long tamano;

        /**
         * Construye un nuevo descriptor de archivo adjunto.
         *
         * @pre nombre != null && !nombre.isEmpty() &&
         *      categoria != null && (categoria.equals("foto") || categoria.equals("fichero") || categoria.equals("video")) &&
         *      tamano >= 0.
         * @post Se crea una instancia de Adjunto con el nombre, la categoría y el tamaño en bytes indicados.
         */
        public Adjunto(String nombre, String categoria, long tamano) {
            this.nombre = nombre;
            this.categoria = categoria;
            this.tamano = tamano;
        }

        /**
         * @pre true.
         * @post Devuelve el nombre del archivo adjunto.
         */
        public String getNombre() { return nombre; }

        /**
         * @pre true.
         * @post Devuelve la categoría del adjunto ("foto", "fichero" o "video").
         */
        public String getCategoria() { return categoria; }

        /**
         * @pre true.
         * @post Devuelve el tamaño del archivo en bytes (>= 0).
         */
        public long getTamano() { return tamano; }

        /**
         * @pre true.
         * @post Devuelve una representación textual legible con la categoría en mayúsculas, el nombre y el tamaño.
         */
        @Override
        public String toString() {
            return "[" + categoria.toUpperCase() + "] " + nombre + " (" + tamano + " bytes)";
        }
    }

    private String id;
    private String titulo;
    private String descripcion;
    private LocalDateTime inicio;
    private LocalDateTime fin;
    private String tipo;            // "individual" o "compartido"
    private String creador;
    private int version;
    private List<String> participantes;
    private List<Adjunto> adjuntos;

    /**
     * Crea un nuevo evento en la agenda.
     *
     * @pre id != null && !id.isEmpty() &&
     *      titulo != null && !titulo.isEmpty() &&
     *      inicio != null && fin != null && !fin.isBefore(inicio) &&
     *      tipo != null && (tipo.equalsIgnoreCase("individual") || tipo.equalsIgnoreCase("compartido")) &&
     *      creador != null && !creador.isEmpty() &&
     *      version >= 1.
     * @post Se inicializa el evento con sus atributos, la lista de participantes contiene al creador
     *       y la lista de adjuntos queda inicialmente vacía.
     */
    public Evento(String id, String titulo, String descripcion,
                  LocalDateTime inicio, LocalDateTime fin,
                  String tipo, String creador, int version) {
        this.id = id;
        this.titulo = titulo;
        this.descripcion = descripcion;
        this.inicio = inicio;
        this.fin = fin;
        this.tipo = tipo;
        this.creador = creador;
        this.version = version;
        this.participantes = new ArrayList<>();
        this.participantes.add(creador);
        this.adjuntos = new ArrayList<>();
    }

    /**
     * Constructor de copia defensiva para evitar ConcurrentModificationException al serializar o devolver eventos.
     *
     * @pre otro != null.
     * @post Crea una copia independiente del evento y de sus listas internas de participantes y adjuntos.
     */
    public Evento(Evento otro) {
        this.id = otro.id;
        this.titulo = otro.titulo;
        this.descripcion = otro.descripcion;
        this.inicio = otro.inicio;
        this.fin = otro.fin;
        this.tipo = otro.tipo;
        this.creador = otro.creador;
        this.version = otro.version;
        this.participantes = new ArrayList<>(otro.participantes);
        this.adjuntos = new ArrayList<>();
        for (Adjunto a : otro.adjuntos) {
            this.adjuntos.add(new Adjunto(a.getNombre(), a.getCategoria(), a.getTamano()));
        }
    }

    /**
     * Comprueba si un usuario tiene permiso para visualizar este evento.
     *
     * @pre usuario != null && !usuario.isEmpty().
     * @post Si el evento es "individual", devuelve true únicamente si usuario coincide con el creador (ignorando mayúsculas).
     *       Si es "compartido", devuelve true si usuario figura en la lista de participantes; false en caso contrario.
     */
    public boolean esVisiblePara(String usuario) {
        if (tipo.equalsIgnoreCase("individual")) {
            return creador.equalsIgnoreCase(usuario);
        }
        for (String p : participantes) {
            if (p.equalsIgnoreCase(usuario)) return true;
        }
        return false;
    }

    /**
     * @pre true.
     * @post Devuelve el identificador único del evento.
     */
    public String getId() { return id; }

    /**
     * @pre true.
     * @post Devuelve el título del evento.
     */
    public String getTitulo() { return titulo; }

    /**
     * @pre titulo != null && !titulo.isEmpty().
     * @post Actualiza el título del evento al nuevo valor indicado.
     */
    public void setTitulo(String titulo) { this.titulo = titulo; }

    /**
     * @pre true.
     * @post Devuelve la descripción del evento (puede ser null o cadena vacía).
     */
    public String getDescripcion() { return descripcion; }

    /**
     * @pre true.
     * @post Actualiza la descripción del evento.
     */
    public void setDescripcion(String descripcion) { this.descripcion = descripcion; }

    /**
     * @pre true.
     * @post Devuelve la fecha y hora de inicio del evento.
     */
    public LocalDateTime getInicio() { return inicio; }

    /**
     * @pre inicio != null && (fin == null || !fin.isBefore(inicio)).
     * @post Actualiza la fecha y hora de inicio del evento.
     */
    public void setInicio(LocalDateTime inicio) { this.inicio = inicio; }

    /**
     * @pre true.
     * @post Devuelve la fecha y hora de finalización del evento.
     */
    public LocalDateTime getFin() { return fin; }

    /**
     * @pre fin != null && (inicio == null || !fin.isBefore(inicio)).
     * @post Actualiza la fecha y hora de finalización del evento.
     */
    public void setFin(LocalDateTime fin) { this.fin = fin; }

    /**
     * @pre true.
     * @post Devuelve el tipo del evento ("individual" o "compartido").
     */
    public String getTipo() { return tipo; }

    /**
     * @pre tipo != null && (tipo.equalsIgnoreCase("individual") || tipo.equalsIgnoreCase("compartido")).
     * @post Actualiza el tipo de visibilidad del evento.
     */
    public void setTipo(String tipo) { this.tipo = tipo; }

    /**
     * @pre true.
     * @post Devuelve el nick del usuario creador del evento.
     */
    public String getCreador() { return creador; }

    /**
     * @pre true.
     * @post Devuelve el número de versión actual del evento para control de concurrencia.
     */
    public int getVersion() { return version; }

    /**
     * @pre true.
     * @post Incrementa en una unidad el número de versión del evento (version == old(version) + 1).
     */
    public void incrementarVersion() { this.version++; }

    /**
     * @pre version >= 1.
     * @post Establece el número de versión del evento al valor indicado.
     */
    public void setVersion(int version) { this.version = version; }

    /**
     * @pre true.
     * @post Devuelve la lista de nicks participantes en el evento.
     */
    public List<String> getParticipantes() { return participantes; }

    /**
     * Añade un participante al evento evitando duplicados sin distinguir mayúsculas.
     *
     * @pre usuario != null && !usuario.isEmpty().
     * @post Si usuario no estaba en la lista de participantes, queda añadido; si ya existía, la lista no se modifica.
     */
    public void addParticipante(String usuario) {
        for (String p : participantes) {
            if (p.equalsIgnoreCase(usuario)) return;
        }
        participantes.add(usuario);
    }

    /**
     * Reinicia la lista de participantes dejando únicamente al creador del evento.
     *
     * @pre creador != null.
     * @post participantes contiene exclusivamente al creador.
     */
    public void reiniciarParticipantes() {
        this.participantes.clear();
        this.participantes.add(this.creador);
    }

    /**
     * @pre true.
     * @post Devuelve la lista de archivos adjuntos asociados al evento.
     */
    public List<Adjunto> getAdjuntos() { return adjuntos; }

    /**
     * Asocia un nuevo archivo adjunto al evento, reemplazando el anterior si ya existía con el mismo nombre.
     *
     * @pre adj != null.
     * @post El adjunto queda incorporado sin duplicados de nombre en la lista de adjuntos del evento.
     */
    public void addAdjunto(Adjunto adj) {
        this.adjuntos.removeIf(a -> a.getNombre().equals(adj.getNombre()));
        this.adjuntos.add(adj);
    }
}