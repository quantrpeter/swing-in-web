package dev.swinginweb.demo;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;

/**
 * SwingPaint — a small drawing application used to demo SwingInWeb.
 *
 * It exercises everything the bridge has to carry: mouse dragging, menus and
 * accelerators, dialogs, sliders, color choosers, text input, keyboard
 * shortcuts and tooltips.
 */
public class SwingPaint {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(SwingPaint::createAndShow);
    }

    private static void createAndShow() {
        try {
            UIManager.setLookAndFeel("javax.swing.plaf.nimbus.NimbusLookAndFeel");
        } catch (Throwable ignored) {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Throwable ignored2) {
                // default L&F
            }
        }

        JFrame frame = new JFrame("SwingPaint · SwingInWeb demo");
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());

        CanvasPanel canvas = new CanvasPanel();
        frame.add(canvas, BorderLayout.CENTER);
        frame.add(buildToolbar(canvas), BorderLayout.NORTH);
        frame.add(buildStatusBar(canvas), BorderLayout.SOUTH);
        frame.setJMenuBar(buildMenuBar(frame, canvas));

        frame.setSize(980, 660);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    // ------------------------------------------------------------ toolbar

    private static JToolBar buildToolbar(CanvasPanel canvas) {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        bar.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));

        JToggleButton pen = new JToggleButton("Pen", iconPen());
        JToggleButton eraser = new JToggleButton("Eraser", iconEraser());
        pen.setSelected(true);
        ButtonGroup tools = new ButtonGroup();
        tools.add(pen);
        tools.add(eraser);
        pen.addActionListener(e -> canvas.setTool(CanvasPanel.Tool.PEN));
        eraser.addActionListener(e -> canvas.setTool(CanvasPanel.Tool.ERASER));
        pen.setToolTipText("Pen (P when canvas focused)");
        eraser.setToolTipText("Eraser (E when canvas focused)");
        bar.add(pen);
        bar.add(eraser);
        bar.addSeparator();

        Color[] palette = {
                Color.BLACK,
                new Color(0xD3, 0x2F, 0x2F),
                new Color(0xF5, 0x7C, 0x00),
                new Color(0xF9, 0xA8, 0x25),
                new Color(0x38, 0x8E, 0x3C),
                new Color(0x19, 0x76, 0xD2),
                new Color(0x7B, 0x1F, 0xA2),
                new Color(0x5D, 0x40, 0x37),
        };
        for (Color c : palette) {
            JButton swatch = new JButton();
            swatch.setPreferredSize(new Dimension(22, 22));
            swatch.setBackground(c);
            swatch.setOpaque(true);
            swatch.setToolTipText(String.format("#%06X", c.getRGB()));
            swatch.addActionListener(e -> canvas.setColor(c));
            bar.add(swatch);
        }

        JButton more = new JButton("More…");
        more.addActionListener(e -> {
            Color chosen = JColorChooser.showDialog(bar, "Choose a color", canvas.getColor());
            if (chosen != null) {
                canvas.setColor(chosen);
            }
        });
        bar.add(more);
        bar.addSeparator();

        bar.add(new JLabel("Size"));
        JSlider size = new JSlider(1, 40, 6);
        size.setPreferredSize(new Dimension(110, 24));
        size.setMaximumSize(new Dimension(110, 24));
        size.addChangeListener(e -> canvas.setBrushSize(size.getValue()));
        bar.add(size);
        bar.addSeparator();

        JButton undo = new JButton("Undo", iconUndo());
        undo.setToolTipText("Undo last stroke (Ctrl+Z while canvas is focused)");
        undo.addActionListener(e -> canvas.undo());
        bar.add(undo);

        JButton clear = new JButton("Clear", iconClear());
        clear.setToolTipText("Clear the canvas (Ctrl+N)");
        clear.addActionListener(e -> canvas.clear());
        bar.add(clear);

        return bar;
    }

    // ---------------------------------------------------------- status bar

    private static JPanel buildStatusBar(CanvasPanel canvas) {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(0, 0, 0, 50)),
                BorderFactory.createEmptyBorder(4, 10, 4, 10)));

        JLabel coords = new JLabel("x: –, y: –");
        coords.setPreferredSize(new Dimension(110, 22));
        bar.add(coords, BorderLayout.WEST);

        JLabel tool = new JLabel();
        bar.add(tool, BorderLayout.CENTER);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.add(new JLabel("Type here:"));
        JTextField note = new JTextField(16);
        note.setToolTipText("Click here and type — keystrokes are streamed to the JVM");
        right.add(note);
        bar.add(right, BorderLayout.EAST);

        canvas.coordsLabel = coords;
        canvas.toolLabel = tool;
        return bar;
    }

    // ------------------------------------------------------------ menu bar

    private static JMenuBar buildMenuBar(java.awt.Frame frame, CanvasPanel canvas) {
        JMenuBar mb = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem newItem = new JMenuItem("New");
        newItem.setAccelerator(KeyStroke.getKeyStroke("control N"));
        newItem.addActionListener(e -> canvas.clear());
        JMenuItem exitItem = new JMenuItem("Exit");
        exitItem.addActionListener(e -> System.exit(0));
        file.add(newItem);
        file.addSeparator();
        file.add(exitItem);

        JMenu edit = new JMenu("Edit");
        JMenuItem undoItem = new JMenuItem("Undo");
        undoItem.addActionListener(e -> canvas.undo());
        edit.add(undoItem);

        JMenu help = new JMenu("Help");
        JMenuItem aboutItem = new JMenuItem("About");
        aboutItem.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "SwingPaint is a demo Java Swing application.\n\n"
                        + "It runs inside a JVM on the server. SwingInWeb captures\n"
                        + "the rendered UI, streams JPEG frames to your browser and\n"
                        + "injects your mouse/keyboard events back into the app —\n"
                        + "no Swing code changes required.",
                "About SwingPaint", JOptionPane.INFORMATION_MESSAGE));
        help.add(aboutItem);

        mb.add(file);
        mb.add(edit);
        mb.add(help);
        return mb;
    }

    // --------------------------------------------------------------- icons

    private static Icon iconPen() {
        return new SwingIcon(g -> {
            g.setColor(new Color(0x19, 0x76, 0xD2));
            g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(3, 13, 12, 4);
        });
    }

    private static Icon iconEraser() {
        return new SwingIcon(g -> {
            g.setColor(new Color(0xE5, 0x73, 0x73));
            g.fillRoundRect(2, 6, 12, 7, 3, 3);
            g.setColor(new Color(0xB0, 0x50, 0x50));
            g.setStroke(new BasicStroke(1f));
            g.drawRoundRect(2, 6, 12, 7, 3, 3);
        });
    }

    private static Icon iconUndo() {
        return new SwingIcon(g -> {
            g.setColor(new Color(0x45, 0x5A, 0x64));
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawArc(3, 4, 10, 9, 30, 200);
            g.fillPolygon(new int[]{3, 8, 4}, new int[]{6, 3, 10}, 3);
        });
    }

    private static Icon iconClear() {
        return new SwingIcon(g -> {
            g.setColor(new Color(0xD3, 0x2F, 0x2F));
            g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(4, 4, 12, 12);
            g.drawLine(12, 4, 4, 12);
        });
    }

    @FunctionalInterface
    private interface Painter {
        void paint(Graphics2D g);
    }

    private record SwingIcon(Painter painter) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create(x, y, getIconWidth(), getIconHeight());
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                painter.paint(g2);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }

    // -------------------------------------------------------- canvas panel

    static final class CanvasPanel extends JComponent {

        enum Tool { PEN, ERASER }

        // Set by the outer class (status bar wiring).
        JLabel coordsLabel;
        JLabel toolLabel;

        private BufferedImage image;
        private final List<BufferedImage> undoStack = new ArrayList<>();
        private Tool tool = Tool.PEN;
        private Color color = Color.BLACK;
        private int brushSize = 6;
        private Point lastPoint;

        CanvasPanel() {
            setFocusable(true);
            setOpaque(true);

            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    pushUndo();
                    lastPoint = e.getPoint();
                    dot(e.getPoint());
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    if (coordsLabel != null) {
                        coordsLabel.setText("x: –, y: –");
                    }
                }
            });

            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    if (lastPoint != null) {
                        Graphics2D g = image.createGraphics();
                        configure(g);
                        g.drawLine(lastPoint.x, lastPoint.y, e.getX(), e.getY());
                        g.dispose();
                        lastPoint = e.getPoint();
                        repaint();
                    }
                    updateCoords(e.getPoint());
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    updateCoords(e.getPoint());
                }
            });

            addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override
                public void componentResized(java.awt.event.ComponentEvent e) {
                    if (image != null) {
                        initImage();
                    }
                }
            });

            // Key bindings while the canvas has focus.
            bind("control Z", "undo", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    undo();
                }
            });
            bind("E", "eraser", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    setTool(Tool.ERASER);
                }
            });
            bind("P", "pen", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    setTool(Tool.PEN);
                }
            });
        }

        private void bind(String keyStroke, String name, AbstractAction action) {
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(keyStroke), name);
            getActionMap().put(name, action);
        }

        private void initImage() {
            int w = Math.max(1, getWidth());
            int h = Math.max(1, getHeight());
            BufferedImage old = image;
            image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.dispose();
            if (old != null) {
                image.getGraphics().drawImage(old, 0, 0, null);
            }
        }

        private void configure(Graphics2D g) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setStroke(new BasicStroke(brushSize, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(tool == Tool.ERASER ? Color.WHITE : color);
        }

        private void dot(Point p) {
            Graphics2D g = image.createGraphics();
            configure(g);
            g.fillOval(p.x - brushSize / 2, p.y - brushSize / 2, brushSize, brushSize);
            g.dispose();
        }

        private void updateCoords(Point p) {
            if (coordsLabel != null) {
                coordsLabel.setText("x: " + p.x + ", y: " + p.y);
            }
        }

        void pushUndo() {
            if (image == null) {
                return;
            }
            BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            copy.getGraphics().drawImage(image, 0, 0, null);
            undoStack.add(copy);
            if (undoStack.size() > 40) {
                undoStack.remove(0);
            }
        }

        void undo() {
            if (!undoStack.isEmpty()) {
                image = undoStack.remove(undoStack.size() - 1);
                repaint();
            }
        }

        void clear() {
            pushUndo();
            if (image != null) {
                Graphics2D g = image.createGraphics();
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, image.getWidth(), image.getHeight());
                g.dispose();
                repaint();
            }
        }

        void setTool(Tool t) {
            this.tool = t;
            updateToolLabel();
        }

        void setColor(Color c) {
            this.color = c;
            this.tool = Tool.PEN;
            updateToolLabel();
        }

        Color getColor() {
            return color;
        }

        void setBrushSize(int s) {
            this.brushSize = s;
            updateToolLabel();
        }

        private void updateToolLabel() {
            if (toolLabel != null) {
                toolLabel.setText("Tool: " + (tool == Tool.ERASER ? "Eraser" : "Pen")
                        + String.format("  ·  Color: #%06X  ·  Size: %d", color.getRGB(), brushSize));
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (image == null || image.getWidth() != getWidth() || image.getHeight() != getHeight()) {
                initImage();
            }
            g.drawImage(image, 0, 0, this);
        }
    }
}