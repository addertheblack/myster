package com.myster.net.datagram.message;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Panel;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.UnknownHostException;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;

import com.general.thread.PromiseFuture;
import com.general.thread.PromiseFutures;
import com.general.util.AnswerDialog;
import com.myster.net.MysterAddress;
import com.myster.net.client.MysterProtocol;
import com.myster.search.ui.ServerStatsFromCache;
import com.myster.tracker.MysterServer;
import com.myster.ui.MysterFrame;
import com.myster.ui.MysterFrameContext;

public class MessageWindow extends MysterFrame {
    public static final boolean NEW_MESSAGE = true;
    public static final boolean FROM_SOMEONE_ELSE = false;
    
    private final JPanel mainPanel;
    private final HeaderPanel header;
    private final GridBagLayout gblayout;
    private final GridBagConstraints gbconstrains;
    private final MessageWindowButtonBar bar;
    private final ServerStatsFromCache getServer;
    private final MysterProtocol protocol;

    private MessageTextArea quoteArea, messageArea;
    private PromiseFuture<MysterAddress> pendingRecipient;

    public MessageWindow(MysterFrameContext context,
                         MysterProtocol protocol,
                         InstantMessage message,
                         ServerStatsFromCache getServer) {
        this(context,
             protocol,
             FROM_SOMEONE_ELSE,
             message.message,
             message.quote,
             message.address,
             getServer);
    }

    public MessageWindow(MysterFrameContext context,
                         MysterProtocol protocol,
                         MysterAddress address,
                         String quote,
                         ServerStatsFromCache getServer) {
        this(context, protocol, NEW_MESSAGE, "", quote, address, getServer);
    }

    public MessageWindow(MysterFrameContext context, MysterProtocol protocol, MysterAddress address) {
        this(context, protocol, NEW_MESSAGE, "", null, address, (_) -> null);
    }

    public MessageWindow(MysterFrameContext context, MysterProtocol protocol) {
        this(context, protocol, NEW_MESSAGE, "", null, null, (_) -> null);
    }

    private MessageWindow(MysterFrameContext context,
                          MysterProtocol protocol,
                          final boolean type,
                          final String message,
                          final String quote,
                          final MysterAddress address,
                          ServerStatsFromCache getServer) {
        super(context);
        this.protocol = protocol;
        this.getServer = getServer;

        setSize(320, 400);

        //Do interface setup: 
        gblayout = new GridBagLayout();
        gbconstrains = new GridBagConstraints();
        gbconstrains.fill = GridBagConstraints.BOTH;
        gbconstrains.ipadx = 1;
        gbconstrains.ipady = 1;
        gbconstrains.insets = new Insets(5, 5, 5, 5);

        mainPanel = new JPanel();
        mainPanel.setBackground(new Color(240, 240, 240));
        mainPanel.setLayout(gblayout);

        header = new HeaderPanel(address, type, getServer);
        addComponent(header, 1, 1, 1, 1, 10, 0);

        bar = new MessageWindowButtonBar(type, address);

        if (quote != null) {
            quoteArea = new MessageTextArea(false, quote, "Quotation: ");
            addComponent(quoteArea, 2, 1, 1, 1, 10, 1);

            SeperatorLine line1 = new SeperatorLine();
            line1.setForeground(new Color(150, 150, 150));
            addComponent(line1, 3, 1, 1, 1, 10, 0);
        }

        if (message != null) {
            messageArea = new MessageTextArea(type, message, "Message: ");
            addComponent(messageArea, 4, 1, 1, 1, 10, 1);

            messageArea.addKeyListener(new KeyListener() {
                public void keyTyped(KeyEvent e) {
                    setSendMessageAllowed(((JTextArea) (e.getSource())).getText());
                }

                public void keyPressed(KeyEvent e) {
                    // nothing
                }

                public void keyReleased(KeyEvent e) {
                    setSendMessageAllowed(((JTextArea) (e.getSource())).getText());
                }
            });

            setSendMessageAllowed(messageArea.getText());
        }

        addComponent(bar, 5, 1, 1, 1, 10, 0);

        add(mainPanel);

        setTitle(address == null ? "Instant Message" : "" + address);

        addComponentListener(new ComponentAdapter() {
            public void componentShown(ComponentEvent e) {
                if (address != null)
                    messageArea.focusBaby();
            }
        });

        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                cancelRecipientLookup();
                setVisible(false);
            }

            public void windowClosed(WindowEvent e) {
                cancelRecipientLookup();
            }
        });
    }

    private void closeThisWindow() {
        close();
        //dispose();
    }

    //This works on mainPanel and not the window itself!
    private void addComponent(Component c, int row, int column, int width, int height, int weightx,
            int weighty) {
        gbconstrains.gridx = column;
        gbconstrains.gridy = row;

        gbconstrains.gridwidth = width;
        gbconstrains.gridheight = height;

        gbconstrains.weightx = weightx;
        gbconstrains.weighty = weighty;

        gblayout.setConstraints(c, gbconstrains);

        mainPanel.add(c);

    }

    private String getMessage() {
        return (messageArea == null ? null : messageArea.getText());
    }

    private String getQuote() {
        return (quoteArea == null ? null : quoteArea.getText());
    }

    private void setSendMessageAllowed(String text) {
        bar.setAcceptEnable(pendingRecipient == null && !text.isEmpty());
    }

    private void sendMessage() {
        String message = getMessage();
        if (pendingRecipient != null || message == null || message.isEmpty()) {
            return;
        }

        String quote = getQuote();
        var lookup = header.resolveAddress();
        pendingRecipient = lookup;
        bar.setAcceptEnable(false);
        header.setAddressEditable(false);
        messageArea.setEditable(false);
        lookup.useEdt().addFinallyCallResultListener(result -> {
            if (pendingRecipient != lookup || !isVisible()) {
                return;
            }
            pendingRecipient = null;
            if (result.isResult()) {
                MessageManager.sendInstantMessage(protocol.getDatagram(), result.getResult(), message, quote);
                closeThisWindow();
                return;
            }

            header.setAddressEditable(true);
            messageArea.setEditable(true);
            setSendMessageAllowed(getMessage());
            if (result.isException()) {
                AnswerDialog.simpleAlert(this, "Could not resolve the recipient's address.");
            }
        });
    }

    private void cancelRecipientLookup() {
        if (pendingRecipient != null) {
            pendingRecipient.cancel();
            pendingRecipient = null;
        }
    }

    private class MessageWindowButtonBar extends Panel {
        private JButton accept; //can be reply or send

        private JButton cancel; //can be dismiss or cancel

        private static final int X_BUTTON_SIZE = 100;

        private static final int Y_BUTTON_SIZE = 25;

        private static final int PADDING = 5;

        public MessageWindowButtonBar(boolean type, MysterAddress address) {
            setLayout(new FlowLayout(FlowLayout.RIGHT));

            accept = new JButton(type == MessageWindow.NEW_MESSAGE ? "Send Message" : "Reply");
            accept.setSize(X_BUTTON_SIZE, Y_BUTTON_SIZE);
            if (type == NEW_MESSAGE) {
                accept.addActionListener(_ -> sendMessage());
            } else {
                accept.addActionListener(_ -> {
                    var reply = new MessageWindow(getMysterFrameContext(), protocol, address, getMessage(), getServer);
                    reply.setBounds(MessageWindow.this.getBounds());
                    reply.setVisible(true);
                    closeThisWindow();
                });
            }
            add(accept);

            cancel = new JButton(type == MessageWindow.NEW_MESSAGE ? "Cancel" : "OK");
            cancel.setSize(X_BUTTON_SIZE, Y_BUTTON_SIZE);
            cancel.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    closeThisWindow();
                }
            });
            add(cancel);
        }

        public Dimension getMinimumSize() {
            return new Dimension(3 * PADDING + 2 * X_BUTTON_SIZE, Y_BUTTON_SIZE + 2 * PADDING);
        }

        public Dimension getPreferredSize() {
            return new Dimension(3 * PADDING + 2 * X_BUTTON_SIZE, Y_BUTTON_SIZE + 2 * PADDING);
        }

        public void setAcceptEnable(boolean isEnabled) {
            accept.setEnabled(isEnabled);
        }

        //MyLayoutManager Basically dsoes nothing
//        private class MyLayoutManager implements LayoutManager {
//            public void addLayoutComponent(String s, Component c) {
//            }
//
//            public void layoutContainer(Container c) {
//                accept.setLocation(getSize().width - X_BUTTON_SIZE - PADDING, PADDING);
//                cancel.setLocation(getSize().width - 2 * X_BUTTON_SIZE - 2 * PADDING, PADDING);
//            }
//
//            public Dimension minimumLayoutSize(Container c) {
//                return new Dimension(1, 1);
//            }
//
//            public Dimension preferredLayoutSize(Container c) {
//                return new Dimension(1, 1);
//            }
//
//            public void removeLayoutComponent(Component c) {
//            }
//        }
    }

}

class HeaderPanel extends JPanel {
    private final JTextField addressField;

    private final JLabel toFrom;

    private final GridBagLayout gblayout;

    private final GridBagConstraints gbconstrains;

    private final MysterAddress address;

    public HeaderPanel(MysterAddress address, final boolean type, ServerStatsFromCache getServer) {
        //Do interface setup:
        gblayout = new GridBagLayout();
        gbconstrains = new GridBagConstraints();
        gbconstrains.fill = GridBagConstraints.BOTH;
        gbconstrains.ipadx = 1;
        gbconstrains.ipady = 1;
        setLayout(gblayout);

        this.address = address;

        toFrom = new JLabel(type == MessageWindow.NEW_MESSAGE ? "To: " : "From: ");
        addComponent(toFrom, 1, 1, 1, 1, 0, 1);

        addressField = new JTextField(40);

        if (address != null) {
            MysterServer server = getServer.get(address);

            String serverName;

            if (server == null) {
                serverName = address.toString();
            } else {
                serverName = (server.getServerName().equals(address.toString()) ? address
                        .toString() : server.getServerName() + " (" + address.toString() + ")");
            }

            addressField.setText(serverName);
            addressField.setEditable(false);
        }

        addComponent(addressField, 1, 2, 1, 1, 1, 1);
    }

    /** Snapshot the field on the EDT. A selected recipient already has a resolved address. */
    PromiseFuture<MysterAddress> resolveAddress() {
        if (address != null) {
            return PromiseFuture.newPromiseFuture(address);
        }
        String text = addressField.getText();
        return PromiseFutures.execute(() -> {
            var recipient = MysterAddress.createMysterAddress(text);
            if (recipient.getInetAddress().isAnyLocalAddress()) {
                throw new UnknownHostException("A wildcard address cannot identify a message recipient");
            }
            return recipient;
        });
    }

    void setAddressEditable(boolean editable) {
        addressField.setEditable(address == null && editable);
    }

    //This works on mainPanel and not the window itself!
    private void addComponent(Component c, int row, int column, int width, int height, int weightx,
            int weighty) {
        gbconstrains.gridx = column;
        gbconstrains.gridy = row;

        gbconstrains.gridwidth = width;
        gbconstrains.gridheight = height;

        gbconstrains.weightx = weightx;
        gbconstrains.weighty = weighty;

        gblayout.setConstraints(c, gbconstrains);

        add(c);
    }
}

class MessageTextArea extends JPanel {
    private JTextArea area;

    public MessageTextArea(boolean editable, String text, String labelText) {
        setLayout(new BorderLayout());

        area = new JTextArea("");
        area.setSize(400, 400);
        area.setWrapStyleWord(true);
        area.setAutoscrolls(true);
        area.setLineWrap(true);
        area.setEditable(editable);
        area.setText(text);

        JScrollPane scrollPane = new JScrollPane(ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                                                 ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getViewport().add(area);
        scrollPane.setDoubleBuffered(true);
        add(scrollPane, "Center");

        JLabel message = new JLabel(labelText);
        add(message, "North");
    }

    public void setText(String text) {
        area.setText(text);
    }

    public String getText() {
        return area.getText();
    }

    void setEditable(boolean editable) {
        area.setEditable(editable);
    }

    public void focusBaby() {
        requestFocus();
        area.requestFocus();
    }

    public void addKeyListener(KeyListener l) {
        area.addKeyListener(l);
    }
}

class SeperatorLine extends JPanel {
    public static final int X_MIN = 1;

    public static final int Y_MIN = 1;

    public Dimension getPreferredSize() {
        return getSize();
    }

    public Dimension getMinimumSize() {
        return new Dimension(X_MIN, Y_MIN);
    }

    public void paint(Graphics g) {
        int x = getSize().width;

        if (x > 1)
            g.drawLine(0, 1, getSize().width, 1);
    }
}
