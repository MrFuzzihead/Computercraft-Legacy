package dan200.computercraft.api.peripheral;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Works out every type a peripheral answers to.
 *
 * <p>
 * {@code peripheral.getType()} returns one string per type, and {@code peripheral.hasType} / {@code peripheral.find}
 * match against all of them. Three sources contribute, and a peripheral may use any combination:
 * </p>
 *
 * <ul>
 * <li>{@link IPeripheral#getType()} — always present, and always first;</li>
 * <li>{@link IMultiTypePeripheral#getTypes()} — this fork's multi-type interface, whose first entry must equal
 * {@code getType()};</li>
 * <li>{@link IPeripheral#getAdditionalTypes()} — the CC: Tweaked 1.120 shape, so an add-on written for 1.120 works
 * without changes.</li>
 * </ul>
 *
 * <p>
 * The result is de-duplicated with the primary type first, so code that only reads the first value keeps working.
 * Additional types are sorted, because {@link IPeripheral#getAdditionalTypes()} returns a {@link Set} and
 * {@code peripheral.getType()} should not return a different order on every run.
 * Duplicates are the normal case: a peripheral implementing both interfaces repeats its primary type in each.
 * </p>
 */
public final class PeripheralTypes {

    private PeripheralTypes() {}

    /**
     * @param peripheral the peripheral to inspect; may be null
     * @return every type, primary first; an empty array for null
     */
    public static String[] typesOf(IPeripheral peripheral) {
        if (peripheral == null) {
            return new String[0];
        }

        List<String> types = new ArrayList<>(4);
        add(types, peripheral.getType());
        if (peripheral instanceof IMultiTypePeripheral) {
            String[] multi = ((IMultiTypePeripheral) peripheral).getTypes();
            if (multi != null) {
                Collections.addAll(types, multi);
            }
        }
        // getAdditionalTypes() is a Set, so sort it: the order of peripheral.getType()'s return values should not
        // depend on hash iteration order, or a program (or a test) sees a different order per run.
        Set<String> additional = peripheral.getAdditionalTypes();
        if (additional != null && !additional.isEmpty()) {
            List<String> sorted = new ArrayList<>(additional);
            Collections.sort(sorted);
            types.addAll(sorted);
        }

        // De-duplicate, keeping the first occurrence so the primary type stays first.
        List<String> unique = new ArrayList<>(types.size());
        for (String type : types) {
            add(unique, type);
        }
        return unique.toArray(new String[0]);
    }

    private static void add(List<String> types, String type) {
        if (type != null && !type.isEmpty() && !types.contains(type)) {
            types.add(type);
        }
    }
}
