package com.validator.spring25.context;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Offline, XXE-safe XML parser that builds a DOM Document while attaching
 * the exact 1-based source line number onto every Element via Node.getUserData("lineNumber").
 */
public final class XmlLineNumberParser {

    public static final String LINE_NUMBER_KEY = "lineNumber";

    private XmlLineNumberParser() {
    }

    public static Document parse(byte[] xmlBytes) throws IOException, SAXException {
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            DocumentBuilder docBuilder = dbf.newDocumentBuilder();
            final Document doc = docBuilder.newDocument();

            SAXParserFactory spf = SAXParserFactory.newInstance();
            spf.setNamespaceAware(true);
            spf.setValidating(false);
            try {
                spf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
                spf.setFeature("http://xml.org/sax/features/external-general-entities", false);
                spf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            } catch (Exception ignored) {
                // Best-effort feature configuration across JDK SAX implementations
            }

            SAXParser saxParser = spf.newSAXParser();
            final Deque<Element> elementStack = new ArrayDeque<Element>();
            final StringBuilder textBuffer = new StringBuilder();

            DefaultHandler handler = new DefaultHandler() {
                private Locator locator;

                @Override
                public void setDocumentLocator(Locator locator) {
                    this.locator = locator;
                }

                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    // Never fetch remote DTD/XSD over the network
                    return new InputSource(new StringReader(""));
                }

                @Override
                public void startElement(String uri, String localName, String qName, Attributes attributes) {
                    flushText();
                    Element el;
                    if (uri != null && !uri.isEmpty()) {
                        el = doc.createElementNS(uri, qName);
                    } else {
                        el = doc.createElement(qName);
                    }
                    for (int i = 0; i < attributes.getLength(); i++) {
                        String attrUri = attributes.getURI(i);
                        String attrQName = attributes.getQName(i);
                        String attrVal = attributes.getValue(i);
                        if (attrUri != null && !attrUri.isEmpty()) {
                            el.setAttributeNS(attrUri, attrQName, attrVal);
                        } else {
                            el.setAttribute(attrQName, attrVal);
                        }
                    }
                    if (locator != null) {
                        el.setUserData(LINE_NUMBER_KEY, Integer.valueOf(locator.getLineNumber()), null);
                    }
                    if (elementStack.isEmpty()) {
                        doc.appendChild(el);
                    } else {
                        elementStack.peek().appendChild(el);
                    }
                    elementStack.push(el);
                }

                @Override
                public void endElement(String uri, String localName, String qName) {
                    flushText();
                    if (!elementStack.isEmpty()) {
                        elementStack.pop();
                    }
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    textBuffer.append(ch, start, length);
                }

                private void flushText() {
                    if (textBuffer.length() > 0) {
                        if (!elementStack.isEmpty()) {
                            elementStack.peek().appendChild(doc.createTextNode(textBuffer.toString()));
                        }
                        textBuffer.setLength(0);
                    }
                }
            };

            saxParser.parse(new ByteArrayInputStream(xmlBytes), handler);
            return doc;
        } catch (SAXException e) {
            throw e;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to parse XML: " + e.getMessage(), e);
        }
    }

    public static int getLineNumber(Node node) {
        if (node == null) {
            return -1;
        }
        Object data = node.getUserData(LINE_NUMBER_KEY);
        if (data instanceof Integer) {
            return ((Integer) data).intValue();
        }
        return -1;
    }

    public static String localName(Element el) {
        String local = el.getLocalName();
        if (local != null && !local.isEmpty()) {
            return local;
        }
        String tag = el.getTagName();
        int colon = tag.indexOf(':');
        return colon >= 0 ? tag.substring(colon + 1) : tag;
    }
}
