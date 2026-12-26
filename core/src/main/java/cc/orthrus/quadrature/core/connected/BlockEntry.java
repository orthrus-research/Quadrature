package cc.orthrus.quadrature.core.connected;

import java.util.Map;

/**
 * A block a section names, {@code "ns:id"} or {@code "ns:id[prop=value,...]"}: the block, and the properties that
 * must have these values.
 */
public record BlockEntry(String block, Map<String, String> properties) {

    public BlockEntry {
        properties = Map.copyOf(properties);
    }

    public boolean admits(Cell cell) {
        if (!block.equals(cell.block())) {
            return false;
        }
        for (Map.Entry<String, String> wanted : properties.entrySet()) {
            if (!wanted.getValue().equals(cell.property(wanted.getKey()))) {
                return false;
            }
        }
        return true;
    }
}
