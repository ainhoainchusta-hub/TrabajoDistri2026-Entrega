package Principal;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

public class InterfazAgenda extends JFrame {

    private final ClienteAgenda cliente;
    private String vistaActual = "MES"; // "MES", "SEMANA", "DIA"
    private LocalDate fechaReferencia = LocalDate.now();
    private String filtroActual = "TODOS"; // "TODOS", "INDIVIDUAL", "COMPARTIDO"
    private Evento eventoSeleccionado;

    private JLabel lblEstadoConexion;
    private JLabel lblTituloFecha;
    private JPanel panelCalendario;
    private JTextField txtBuscar;
    private JComboBox<String> cmbFiltro;

    private JTextArea txtDetalleEvento;
    private DefaultListModel<Evento.Adjunto> modeloAdjuntos;
    private JList<Evento.Adjunto> listaAdjuntos;

    /**
     * Construye la ventana principal de la agenda colaborativa y configura los eventos de interfaz.
     *
     * @pre cliente != null && cliente.getUsuario() != null.
     * @post La interfaz gráfica queda inicializada, suscrita a las notificaciones push UDP del cliente,
     *       y carga inicialmente la vista mensual actual.
     */
    public InterfazAgenda(ClienteAgenda cliente) {
        this.cliente = cliente;
        setTitle("Agenda Colaborativa - Usuario: " + cliente.getUsuario());
        setSize(1100, 700);
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setLocationRelativeTo(null);

        inicializarComponentes();

        // Refresco automático cuando otro dispositivo modifica un evento compartido
        cliente.setOnNotificacionPush(new ClienteAgenda.NotificacionListener() {
            @Override
            public void alRecibir(String msg) {
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        lblEstadoConexion.setText(" Actualización recibida: " + msg);
                        cargarVista();
                    }
                });
            }
        });

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cliente.desconectar();
                dispose();
                System.exit(0);
            }
        });

        cargarVista();
    }

    /**
     * Inicializa y distribuye todos los paneles, barras de herramientas y botones de la ventana.
     *
     * @pre true.
     * @post Quedan creados el panel superior (navegación, vistas, filtros y búsqueda con soporte Enter),
     *       el panel central (cuadrícula de calendario), el panel derecho (detalle y adjuntos)
     *       y la barra de estado inferior.
     */
    private void inicializarComponentes() {
        setLayout(new BorderLayout(8, 8));

        JPanel panelNorte = new JPanel(new BorderLayout(5, 5));
        panelNorte.setBorder(new EmptyBorder(8, 8, 4, 8));

        JPanel panelVistas = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        JButton btnAnt = new JButton("<");
        JButton btnHoy = new JButton("Hoy");
        JButton btnSig = new JButton(">");
        lblTituloFecha = new JLabel("", SwingConstants.CENTER);
        lblTituloFecha.setFont(new Font("SansSerif", Font.BOLD, 14));
        lblTituloFecha.setPreferredSize(new Dimension(210, 25));

        JButton btnMes = new JButton("Mes");
        JButton btnSemana = new JButton("Semana");
        JButton btnDia = new JButton("Día");

        btnAnt.addActionListener(e -> moverFecha(-1));
        btnHoy.addActionListener(e -> { fechaReferencia = LocalDate.now(); cargarVista(); });
        btnSig.addActionListener(e -> moverFecha(1));

        btnMes.addActionListener(e -> { vistaActual = "MES"; cargarVista(); });
        btnSemana.addActionListener(e -> { vistaActual = "SEMANA"; cargarVista(); });
        btnDia.addActionListener(e -> { vistaActual = "DIA"; cargarVista(); });

        panelVistas.add(btnAnt);
        panelVistas.add(btnHoy);
        panelVistas.add(btnSig);
        panelVistas.add(lblTituloFecha);
        panelVistas.add(btnMes);
        panelVistas.add(btnSemana);
        panelVistas.add(btnDia);

        JPanel panelAcciones = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        cmbFiltro = new JComboBox<>(new String[]{"TODOS", "INDIVIDUAL", "COMPARTIDO"});
        cmbFiltro.addActionListener(e -> {
            filtroActual = (String) cmbFiltro.getSelectedItem();
            cargarVista();
        });

        txtBuscar = new JTextField(12);
        txtBuscar.addActionListener(e -> ejecutarBusqueda());
        JButton btnBuscar = new JButton("Buscar");
        btnBuscar.addActionListener(e -> ejecutarBusqueda());

        JButton btnNuevo = new JButton("+ Nuevo Evento");
        btnNuevo.addActionListener(e -> abrirDialogoCrear());

        JButton btnExportar = new JButton("Copia XML");
        btnExportar.addActionListener(e -> exportarCopiaXML());

        panelAcciones.add(new JLabel("Filtro:"));
        panelAcciones.add(cmbFiltro);
        panelAcciones.add(txtBuscar);
        panelAcciones.add(btnBuscar);
        panelAcciones.add(btnNuevo);
        panelAcciones.add(btnExportar);

        panelNorte.add(panelVistas, BorderLayout.WEST);
        panelNorte.add(panelAcciones, BorderLayout.EAST);
        add(panelNorte, BorderLayout.NORTH);

        //CALENDARIO
        panelCalendario = new JPanel();
        JScrollPane scrollCal = new JScrollPane(panelCalendario);
        add(scrollCal, BorderLayout.CENTER);

        //DETALLE Y ADJUNTOS
        JPanel panelDetalle = new JPanel(new BorderLayout(5, 5));
        panelDetalle.setPreferredSize(new Dimension(330, 0));
        panelDetalle.setBorder(new EmptyBorder(4, 4, 4, 8));

        txtDetalleEvento = new JTextArea("Selecciona un evento para ver su detalle.");
        txtDetalleEvento.setEditable(false);
        txtDetalleEvento.setLineWrap(true);
        txtDetalleEvento.setWrapStyleWord(true);

        JPanel panelBotonesEv = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton btnEditar = new JButton("Editar");
        JButton btnBorrar = new JButton("Borrar");
        btnEditar.addActionListener(e -> abrirDialogoEditar());
        btnBorrar.addActionListener(e -> borrarEventoSeleccionado());
        panelBotonesEv.add(btnEditar);
        panelBotonesEv.add(btnBorrar);

        JPanel panelTopDetalle = new JPanel(new BorderLayout());
        panelTopDetalle.add(new JLabel("Detalle del Evento:"), BorderLayout.NORTH);
        panelTopDetalle.add(new JScrollPane(txtDetalleEvento), BorderLayout.CENTER);
        panelTopDetalle.add(panelBotonesEv, BorderLayout.SOUTH);

        modeloAdjuntos = new DefaultListModel<>();
        listaAdjuntos = new JList<>(modeloAdjuntos);

        JPanel panelBotonesAdj = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton btnSubirAdj = new JButton("Subir Adjunto");
        JButton btnDescargarAdj = new JButton("Descargar / Abrir");
        btnSubirAdj.addActionListener(e -> subirAdjunto());
        btnDescargarAdj.addActionListener(e -> descargarAdjunto());
        panelBotonesAdj.add(btnSubirAdj);
        panelBotonesAdj.add(btnDescargarAdj);

        JPanel panelBottomAdj = new JPanel(new BorderLayout());
        panelBottomAdj.add(new JLabel("Adjuntos (Fotos, Ficheros, Vídeos):"), BorderLayout.NORTH);
        panelBottomAdj.add(new JScrollPane(listaAdjuntos), BorderLayout.CENTER);
        panelBottomAdj.add(panelBotonesAdj, BorderLayout.SOUTH);

        JSplitPane splitDerecho = new JSplitPane(JSplitPane.VERTICAL_SPLIT, panelTopDetalle, panelBottomAdj);
        splitDerecho.setDividerLocation(260);
        panelDetalle.add(splitDerecho, BorderLayout.CENTER);
        add(panelDetalle, BorderLayout.EAST);


        lblEstadoConexion = new JLabel();
        lblEstadoConexion.setBorder(new EmptyBorder(4, 8, 6, 8));
        actualizarEstadoConexion();
        add(lblEstadoConexion, BorderLayout.SOUTH);
    }

    /**
     * Actualiza la etiqueta inferior reflejando el estado real de la conexión con el servidor.
     *
     * @pre lblEstadoConexion != null.
     * @post Muestra "Conectado al servidor" o "MODO OFFLINE" según cliente.isConectado().
     */
    private void actualizarEstadoConexion() {
        String estado = cliente.isConectado() ? "Conectado al servidor" : "MODO OFFLINE (Solo lectura desde caché XML)";
        lblEstadoConexion.setText(" " + estado + " | Azul = Individual | Verde = Compartido");
    }

    /**
     * Desplaza la fecha de referencia hacia atrás o hacia adelante según la vista activa.
     *
     * @pre direccion == -1 || direccion == 1.
     * @post Actualiza fechaReferencia sumando o restando 1 mes, 1 semana o 1 día y recarga la vista.
     */
    private void moverFecha(int direccion) {
        if (vistaActual.equals("MES")) {
            fechaReferencia = fechaReferencia.plusMonths(direccion);
        } else if (vistaActual.equals("SEMANA")) {
            fechaReferencia = fechaReferencia.plusWeeks(direccion);
        } else {
            fechaReferencia = fechaReferencia.plusDays(direccion);
        }
        cargarVista();
    }

    /**
     * Consulta en segundo plano los eventos de la vista actual, repinta el calendario
     * y sincroniza o limpia el panel de detalle del evento seleccionado.
     *
     * @pre vistaActual != null && fechaReferencia != null && filtroActual != null.
     * @post El panelCalendario queda actualizado sin bloquear el EDT y el panel de detalle refleja
     *       el estado actual del evento seleccionado (o se limpia si ya no existe).
     */
    private void cargarVista() {
        final String vista = vistaActual;
        final LocalDate fecha = fechaReferencia;
        final String filtro = filtroActual;

        new SwingWorker<List<Evento>, Void>() {
            @Override
            protected List<Evento> doInBackground() {
                return cliente.listarEventos(vista, fecha, filtro);
            }

            @Override
            protected void done() {
                try {
                    List<Evento> eventos = get();
                    actualizarEstadoConexion();
                    panelCalendario.removeAll();

                    if (vista.equals("MES")) {
                        pintarVistaMes(eventos);
                    } else if (vista.equals("SEMANA")) {
                        pintarVistaSemana(eventos);
                    } else {
                        pintarVistaDia(eventos);
                    }

                    if (eventoSeleccionado != null) {
                        Evento encontrado = null;
                        for (Evento ev : eventos) {
                            if (ev.getId().equals(eventoSeleccionado.getId())) {
                                encontrado = ev;
                                break;
                            }
                        }
                        if (encontrado != null) {
                            mostrarDetalleEvento(encontrado);
                        } else {
                            limpiarDetalleEvento();
                        }
                    }

                    panelCalendario.revalidate();
                    panelCalendario.repaint();
                } catch (Exception ex) {
                    System.err.println("Error al cargar vista: " + ex.getMessage());
                }
            }
        }.execute();
    }

    /**
     * Limpia la selección actual y vacía el panel derecho de detalle y adjuntos.
     *
     * @pre true.
     * @post eventoSeleccionado == null, txtDetalleEvento muestra el texto inicial y modeloAdjuntos queda vacío.
     */
    private void limpiarDetalleEvento() {
        eventoSeleccionado = null;
        txtDetalleEvento.setText("Selecciona un evento para ver su detalle.");
        modeloAdjuntos.clear();
    }

    /**
     * Dibuja la cuadrícula mensual para el mes de fechaReferencia.
     *
     * @pre eventos != null.
     * @post panelCalendario muestra los 7 días de la semana y las celdas del mes con los eventos de cada día.
     */
    private void pintarVistaMes(List<Evento> eventos) {
        YearMonth ym = YearMonth.from(fechaReferencia);
        lblTituloFecha.setText(ym.getMonth() + " " + ym.getYear());

        panelCalendario.setLayout(new GridLayout(0, 7, 4, 4));
        String[] diasSemana = {"Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"};
        for (String d : diasSemana) {
            JLabel lbl = new JLabel(d, SwingConstants.CENTER);
            lbl.setFont(new Font("SansSerif", Font.BOLD, 12));
            panelCalendario.add(lbl);
        }

        LocalDate primero = ym.atDay(1);
        int huecosIniciales = primero.getDayOfWeek().getValue() - 1;
        for (int i = 0; i < huecosIniciales; i++) {
            panelCalendario.add(new JPanel());
        }

        for (int dia = 1; dia <= ym.lengthOfMonth(); dia++) {
            LocalDate fechaCelda = ym.atDay(dia);
            JPanel celda = crearPanelDia(fechaCelda, eventos);
            panelCalendario.add(celda);
        }
    }

    /**
     * Dibuja las 7 columnas de lunes a domingo de la semana que contiene fechaReferencia.
     *
     * @pre eventos != null.
     * @post panelCalendario muestra 7 columnas correspondientes a la semana con los eventos ordenados por hora.
     */
    private void pintarVistaSemana(List<Evento> eventos) {
        LocalDate lunes = fechaReferencia.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate domingo = lunes.plusDays(6);
        lblTituloFecha.setText("Semana " + lunes + " a " + domingo);

        panelCalendario.setLayout(new GridLayout(1, 7, 5, 5));
        for (int i = 0; i < 7; i++) {
            LocalDate dia = lunes.plusDays(i);
            panelCalendario.add(crearPanelDia(dia, eventos));
        }
    }

    /**
     * Dibuja la lista cronológica de eventos para el día fechaReferencia.
     *
     * @pre eventos != null.
     * @post panelCalendario muestra todos los eventos del día seleccionado con su franja horaria y tipo.
     */
    private void pintarVistaDia(List<Evento> eventos) {
        lblTituloFecha.setText("Día: " + fechaReferencia);
        panelCalendario.setLayout(new BorderLayout());
        panelCalendario.add(crearPanelDia(fechaReferencia, eventos), BorderLayout.CENTER);
    }

    /**
     * Crea un contenedor visual para un día concreto con los botones de los eventos que solapan en esa fecha.
     *
     * @pre fecha != null && eventos != null.
     * @post Devuelve un JPanel con la cabecera del día y botones diferenciados por color para cada evento,
     *       indicando "(cont.)" en días posteriores al inicio en eventos de varios días.
     */
    private JPanel crearPanelDia(LocalDate fecha, List<Evento> eventos) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createLineBorder(Color.LIGHT_GRAY));
        if (fecha.equals(LocalDate.now())) {
            panel.setBackground(new Color(255, 250, 220));
        } else {
            panel.setBackground(Color.WHITE);
        }

        JLabel lblDia = new JLabel(" " + fecha.getDayOfMonth() + "/" + fecha.getMonthValue());
        lblDia.setFont(new Font("SansSerif", Font.BOLD, 11));
        panel.add(lblDia);

        DateTimeFormatter fmtHora = DateTimeFormatter.ofPattern("HH:mm");
        for (Evento ev : eventos) {
            LocalDate ini = ev.getInicio().toLocalDate();
            LocalDate fin = ev.getFin().toLocalDate();
            if (!fecha.isBefore(ini) && !fecha.isAfter(fin)) {
                String prefijoHora = fecha.equals(ini) ? ev.getInicio().format(fmtHora) : "(cont.)";
                JButton btnEv = new JButton(prefijoHora + " " + ev.getTitulo());
                btnEv.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
                btnEv.setHorizontalAlignment(SwingConstants.LEFT);
                btnEv.setMargin(new Insets(1, 3, 1, 3));

                if (ev.getTipo().equalsIgnoreCase("compartido")) {
                    btnEv.setBackground(new Color(200, 240, 200));
                } else {
                    btnEv.setBackground(new Color(205, 225, 250));
                }
                btnEv.addActionListener(e -> mostrarDetalleEvento(ev));
                panel.add(btnEv);
            }
        }
        return panel;
    }

    /**
     * Muestra en el panel derecho toda la información y adjuntos del evento seleccionado.
     *
     * @pre ev != null.
     * @post Actualiza eventoSeleccionado, rellena txtDetalleEvento y carga modeloAdjuntos.
     */
    private void mostrarDetalleEvento(Evento ev) {
        this.eventoSeleccionado = ev;
        StringBuilder sb = new StringBuilder();
        sb.append("ID: ").append(ev.getId()).append(" (v").append(ev.getVersion()).append(")\n");
        sb.append("Título: ").append(ev.getTitulo()).append("\n");
        sb.append("Tipo: ").append(ev.getTipo().toUpperCase()).append("\n");
        sb.append("Creador: ").append(ev.getCreador()).append("\n");
        sb.append("Inicio: ").append(ev.getInicio()).append("\n");
        sb.append("Fin: ").append(ev.getFin()).append("\n");
        sb.append("Participantes: ").append(String.join(", ", ev.getParticipantes())).append("\n");
        sb.append("Descripción:\n").append(ev.getDescripcion());
        txtDetalleEvento.setText(sb.toString());

        modeloAdjuntos.clear();
        for (Evento.Adjunto adj : ev.getAdjuntos()) {
            modeloAdjuntos.addElement(adj);
        }
    }

    /**
     * Ejecuta una búsqueda por palabra clave en segundo plano y muestra los resultados.
     *
     * @pre txtBuscar != null.
     * @post Pinta los eventos coincidentes en el panel central sin bloquear el EDT.
     */
    private void ejecutarBusqueda() {
        String texto = txtBuscar.getText().trim();
        if (texto.isEmpty()) {
            cargarVista();
            return;
        }
        new SwingWorker<List<Evento>, Void>() {
            @Override
            protected List<Evento> doInBackground() {
                return cliente.buscarEventos(texto, null, null);
            }

            @Override
            protected void done() {
                try {
                    List<Evento> resultados = get();
                    actualizarEstadoConexion();
                    panelCalendario.removeAll();
                    panelCalendario.setLayout(new BoxLayout(panelCalendario, BoxLayout.Y_AXIS));
                    lblTituloFecha.setText("Resultados: \"" + texto + "\"");

                    for (Evento ev : resultados) {
                        JButton btn = new JButton(ev.getInicio() + " - " + ev.getTitulo() + " [" + ev.getTipo() + "]");
                        btn.addActionListener(e -> mostrarDetalleEvento(ev));
                        panelCalendario.add(btn);
                    }
                    panelCalendario.revalidate();
                    panelCalendario.repaint();
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(InterfazAgenda.this, "Error en búsqueda: " + ex.getMessage());
                }
            }
        }.execute();
    }

    /**
     * Abre un formulario modal para crear un evento individual o compartido y lo envía en segundo plano.
     *
     * @pre true.
     * @post Si el usuario confirma con título no vacío y fechas válidas, envía la creación al servidor
     *       mediante SwingWorker y recarga la vista.
     */
    private void abrirDialogoCrear() {
        JTextField txtTit = new JTextField();
        JTextField txtDesc = new JTextField();
        JTextField txtIni = new JTextField(fechaReferencia + "T10:00");
        JTextField txtFin = new JTextField(fechaReferencia + "T11:00");
        JComboBox<String> cmbTipo = new JComboBox<>(new String[]{"individual", "compartido"});
        JTextField txtPart = new JTextField();

        Object[] campos = {
            "Título:", txtTit,
            "Descripción:", txtDesc,
            "Inicio (YYYY-MM-DDTHH:MM):", txtIni,
            "Fin (YYYY-MM-DDTHH:MM):", txtFin,
            "Tipo:", cmbTipo,
            "Participantes extra (separados por coma):", txtPart
        };

        int res = JOptionPane.showConfirmDialog(this, campos, "Nuevo Evento", JOptionPane.OK_CANCEL_OPTION);
        if (res == JOptionPane.OK_OPTION) {
            String titulo = txtTit.getText().trim();
            if (titulo.isEmpty()) {
                JOptionPane.showMessageDialog(this, "El título no puede estar vacío.", "Datos inválidos", JOptionPane.WARNING_MESSAGE);
                return;
            }
            try {
                LocalDateTime ini = LocalDateTime.parse(txtIni.getText().trim());
                LocalDateTime fin = LocalDateTime.parse(txtFin.getText().trim());
                if (fin.isBefore(ini)) {
                    JOptionPane.showMessageDialog(this, "La fecha/hora de fin no puede ser anterior al inicio.", "Datos inválidos", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                String desc = txtDesc.getText().trim();
                String tipo = (String) cmbTipo.getSelectedItem();
                String part = txtPart.getText().trim();

                new SwingWorker<String, Void>() {
                    @Override
                    protected String doInBackground() {
                        return cliente.crearEvento(titulo, desc, ini, fin, tipo, part);
                    }

                    @Override
                    protected void done() {
                        try {
                            String resp = get();
                            actualizarEstadoConexion();
                            if (resp.startsWith("ERROR:")) {
                                JOptionPane.showMessageDialog(InterfazAgenda.this, resp, "Error", JOptionPane.ERROR_MESSAGE);
                            } else {
                                cargarVista();
                            }
                        } catch (Exception ex) {
                            JOptionPane.showMessageDialog(InterfazAgenda.this, "Error: " + ex.getMessage());
                        }
                    }
                }.execute();
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Formato de fecha inválido: " + ex.getMessage());
            }
        }
    }

    /**
     * Abre un formulario para editar el evento seleccionado validando conflictos de versión en segundo plano.
     *
     * @pre true.
     * @post Si hay evento seleccionado y el usuario confirma con datos válidos, envía la edición
     *       mediante SwingWorker; si hay conflicto, avisa al usuario y recarga la agenda.
     */
    private void abrirDialogoEditar() {
        if (eventoSeleccionado == null) {
            JOptionPane.showMessageDialog(this, "Selecciona primero un evento.");
            return;
        }
        JTextField txtTit = new JTextField(eventoSeleccionado.getTitulo());
        JTextField txtDesc = new JTextField(eventoSeleccionado.getDescripcion());
        JTextField txtIni = new JTextField(eventoSeleccionado.getInicio().toString());
        JTextField txtFin = new JTextField(eventoSeleccionado.getFin().toString());
        JComboBox<String> cmbTipo = new JComboBox<>(new String[]{"individual", "compartido"});
        cmbTipo.setSelectedItem(eventoSeleccionado.getTipo());
        JTextField txtPart = new JTextField(String.join(",", eventoSeleccionado.getParticipantes()));

        Object[] campos = {
            "Título:", txtTit, "Descripción:", txtDesc,
            "Inicio:", txtIni, "Fin:", txtFin,
            "Tipo:", cmbTipo, "Participantes:", txtPart
        };

        int res = JOptionPane.showConfirmDialog(this, campos, "Editar Evento " + eventoSeleccionado.getId(), JOptionPane.OK_CANCEL_OPTION);
        if (res == JOptionPane.OK_OPTION) {
            String nuevoTitulo = txtTit.getText().trim();
            if (nuevoTitulo.isEmpty()) {
                JOptionPane.showMessageDialog(this, "El título no puede estar vacío.", "Datos inválidos", JOptionPane.WARNING_MESSAGE);
                return;
            }
            try {
                LocalDateTime ini = LocalDateTime.parse(txtIni.getText().trim());
                LocalDateTime fin = LocalDateTime.parse(txtFin.getText().trim());
                if (fin.isBefore(ini)) {
                    JOptionPane.showMessageDialog(this, "La fecha/hora de fin no puede ser anterior al inicio.", "Datos inválidos", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                String idEv = eventoSeleccionado.getId();
                int verEv = eventoSeleccionado.getVersion();
                String desc = txtDesc.getText().trim();
                String tipo = (String) cmbTipo.getSelectedItem();
                String part = txtPart.getText().trim();

                new SwingWorker<String, Void>() {
                    @Override
                    protected String doInBackground() {
                        return cliente.editarEvento(idEv, verEv, nuevoTitulo, desc, ini, fin, tipo, part);
                    }

                    @Override
                    protected void done() {
                        try {
                            String resp = get();
                            actualizarEstadoConexion();
                            if (resp.startsWith("CONFLICTO:")) {
                                JOptionPane.showMessageDialog(InterfazAgenda.this,
                                        "Otro dispositivo modificó el evento antes (" + resp + "). Se recargará la vista.",
                                        "Conflicto de Edición", JOptionPane.WARNING_MESSAGE);
                            } else if (resp.startsWith("ERROR:")) {
                                JOptionPane.showMessageDialog(InterfazAgenda.this, resp, "Error", JOptionPane.ERROR_MESSAGE);
                            }
                            cargarVista();
                        } catch (Exception ex) {
                            JOptionPane.showMessageDialog(InterfazAgenda.this, "Error: " + ex.getMessage());
                        }
                    }
                }.execute();
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Datos inválidos: " + ex.getMessage());
            }
        }
    }

    /**
     * Elimina el evento actualmente seleccionado en segundo plano previa confirmación.
     *
     * @pre true.
     * @post Si el usuario confirma, solicita la eliminación al servidor mediante SwingWorker y refresca la interfaz.
     */
    private void borrarEventoSeleccionado() {
        if (eventoSeleccionado == null) return;
        int conf = JOptionPane.showConfirmDialog(this, "¿Borrar evento '" + eventoSeleccionado.getTitulo() + "'?",
                "Confirmar", JOptionPane.YES_NO_OPTION);
        if (conf == JOptionPane.YES_OPTION) {
            String idEv = eventoSeleccionado.getId();
            new SwingWorker<String, Void>() {
                @Override
                protected String doInBackground() {
                    return cliente.borrarEvento(idEv);
                }

                @Override
                protected void done() {
                    try {
                        String resp = get();
                        actualizarEstadoConexion();
                        if (resp.startsWith("ERROR:")) {
                            JOptionPane.showMessageDialog(InterfazAgenda.this, resp, "Error", JOptionPane.ERROR_MESSAGE);
                        } else {
                            limpiarDetalleEvento();
                            cargarVista();
                        }
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(InterfazAgenda.this, "Error: " + ex.getMessage());
                    }
                }
            }.execute();
        }
    }

    /**
     * Permite elegir un fichero local (foto, fichero o vídeo) y subirlo en segundo plano al evento seleccionado.
     *
     * @pre true.
     * @post Si se selecciona evento, categoría y archivo válido, sube sus bytes al servidor en un SwingWorker
     *       sin bloquear la interfaz y recarga la vista al finalizar.
     */
    private void subirAdjunto() {
        if (eventoSeleccionado == null) {
            JOptionPane.showMessageDialog(this, "Selecciona primero un evento.");
            return;
        }
        String[] categorias = {"foto", "fichero", "video"};
        String cat = (String) JOptionPane.showInputDialog(this, "Tipo de adjunto:", "Categoría",
                JOptionPane.QUESTION_MESSAGE, null, categorias, categorias[0]);
        if (cat == null) return;

        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = chooser.getSelectedFile();
            String idEv = eventoSeleccionado.getId();
            lblEstadoConexion.setText(" Subiendo " + f.getName() + "...");

            new SwingWorker<String, Void>() {
                @Override
                protected String doInBackground() {
                    return cliente.subirAdjunto(idEv, cat, f);
                }

                @Override
                protected void done() {
                    try {
                        String resp = get();
                        actualizarEstadoConexion();
                        JOptionPane.showMessageDialog(InterfazAgenda.this, resp);
                        cargarVista();
                    } catch (Exception ex) {
                        actualizarEstadoConexion();
                        JOptionPane.showMessageDialog(InterfazAgenda.this, "Error al subir: " + ex.getMessage());
                    }
                }
            }.execute();
        }
    }

    /**
     * Descarga en segundo plano el adjunto seleccionado a la carpeta local 'descargas_cliente' e intenta abrirlo.
     *
     * @pre true.
     * @post Si hay adjunto seleccionado y existe en el servidor, se descarga completo en local mediante SwingWorker
     *       sin congelar la interfaz.
     */
    private void descargarAdjunto() {
        Evento.Adjunto adj = listaAdjuntos.getSelectedValue();
        if (eventoSeleccionado == null || adj == null) {
            JOptionPane.showMessageDialog(this, "Selecciona un adjunto de la lista.");
            return;
        }
        String idEv = eventoSeleccionado.getId();
        String nombreAdj = adj.getNombre();
        File carpetaLocal = new File("descargas_cliente");
        lblEstadoConexion.setText(" Descargando " + nombreAdj + "...");

        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                return cliente.descargarAdjunto(idEv, nombreAdj, carpetaLocal, 0, -1);
            }

            @Override
            protected void done() {
                try {
                    String resp = get();
                    actualizarEstadoConexion();
                    if (resp.startsWith("OK:")) {
                        File descargado = new File(resp.substring(3));
                        JOptionPane.showMessageDialog(InterfazAgenda.this, "Descargado en: " + descargado.getAbsolutePath());
                        try {
                            if (Desktop.isDesktopSupported()) {
                                Desktop.getDesktop().open(descargado);
                            }
                        } catch (Exception ignored) {}
                    } else {
                        JOptionPane.showMessageDialog(InterfazAgenda.this, resp, "Error", JOptionPane.ERROR_MESSAGE);
                    }
                } catch (Exception ex) {
                    actualizarEstadoConexion();
                    JOptionPane.showMessageDialog(InterfazAgenda.this, "Error al descargar: " + ex.getMessage());
                }
            }
        }.execute();
    }

    /**
     * Solicita en segundo plano al servidor la descarga de la copia XML local de la agenda del usuario.
     *
     * @pre true.
     * @post Informa mediante diálogo si la copia XML se guardó correctamente en el equipo.
     */
    private void exportarCopiaXML() {
        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() {
                return cliente.exportarCopiaXMLLocal();
            }

            @Override
            protected void done() {
                try {
                    boolean ok = get();
                    actualizarEstadoConexion();
                    if (ok) {
                        JOptionPane.showMessageDialog(InterfazAgenda.this,
                                "Copia XML guardada en agenda_local_" + cliente.getUsuario() + ".xml");
                    } else {
                        JOptionPane.showMessageDialog(InterfazAgenda.this,
                                "No se pudo exportar la copia XML (¿sin conexión?).");
                    }
                } catch (Exception ex) {
                    actualizarEstadoConexion();
                    JOptionPane.showMessageDialog(InterfazAgenda.this, "Error al exportar: " + ex.getMessage());
                }
            }
        }.execute();
    }

    /**
     * Punto de entrada del cliente con interfaz gráfica: solicita nick y dispositivo y arranca la ventana.
     *
     * @pre args != null.
     * @post Valida el nick, solicita dispositivo, intenta conectar con el servidor y muestra la ventana principal.
     */
    public static void main(String[] args) {
        String nick = JOptionPane.showInputDialog(null, "Introduce tu nick (letras, números, ., _, -):", "Inicio de Sesión", JOptionPane.QUESTION_MESSAGE);
        if (nick == null || !nick.trim().matches("^[a-zA-Z0-9._-]{1,32}$")) {
            if (nick != null) {
                JOptionPane.showMessageDialog(null, "Nick inválido. Usa entre 1 y 32 caracteres (letras, números, ., _, -).");
            }
            return;
        }

        String disp = JOptionPane.showInputDialog(null, "Nombre de este dispositivo (ej: Portatil, Movil):", "Dispositivo", JOptionPane.QUESTION_MESSAGE);
        if (disp == null) disp = "PC";

        ClienteAgenda cliente = new ClienteAgenda("localhost", ServidorAgenda.PUERTO_TCP);
        cliente.conectarYLogin(nick.trim(), disp.trim());

        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                new InterfazAgenda(cliente).setVisible(true);
            }
        });
    }
}