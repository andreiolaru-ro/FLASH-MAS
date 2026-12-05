/*******************************************************************************
 * Copyright (C) 2021 Andrei Olaru.
 *
 * This file is part of Flash-MAS. The CONTRIBUTORS.md file lists people who have been previously involved with this project.
 *
 * Flash-MAS is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or any later version.
 *
 * Flash-MAS is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with Flash-MAS.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package net.xqhs.flash.core.agent;

import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import net.xqhs.flash.core.util.MultiValueMap;

/**
 * The <i>wave</i> is a type of event that conveys information between two entities, whether these entities are agents,
 * shards inside different agents, or shards inside the same agent.
 * <p>
 * A <i>wave</i> has a source and one or more possible destinations, all of which are <i>endpoints</i>, as well as a
 * content and any number of other properties. Since {@link AgentWave} extends {@link MultiValueMap}, all properties are
 * accessible via their keys.
 * <p>
 * In order to facilitate routing waves, we define the following elements of a wave (for which there are methods
 * defined):
 * <ul>
 * <li>the content - property {@link #CONTENT}. The main content of the wave.
 * <li>path elements of the source endpoint - values of the property {@link #SOURCE_ELEMENT}.
 * <li>the destinations, as complete endpoints - values of the property {@link #COMPLETE_DESTINATION}.
 * <ul>
 * <li>There may be multiple destinations for a wave, in which case the wave is a <i>multicast</i> wave (see
 * {@link #isMulticast()}).
 * <li>The first complete destination is the <i>current</i> destination of the wave.
 * </ul>
 * <li>path elements of the <i>current</i> destination - values of the property {@link #DESTINATION_ELEMENT}.
 * <ul>
 * <li>The destination elements are always in sync with the current destination (the first entry in the {@link #COMPLETE_DESTINATION} key):
 * the elements are the path elements of the first complete destination, joined by the {@link #ADDRESS_SEPARATOR} (see
 * {@link #recomputeCompleteDestination()}). All the methods that change the destination elements also update the first
 * complete destination; the other complete destinations are not changed.
 * <li>Routers of the wave may remove the elements that have already been considered in the routing (see
 * {@link #popDestinationElement()}), leaving the next element to be processed by the next router. The first complete
 * destination is always modified accordingly.
 * <li>For a <i>multicast</i> wave, routers can use {@link #splitByDestination()} to obtain one single-destination (<i>unicast</i>) wave for
 * each destination.
 * </ul>
 * </ul>
 * <p>
 * TODO: add functionality to support multiple content elements?
 *
 * @author Andrei Olaru
 */
public class AgentWave extends AgentEvent {
    /**
     * The serial UID.
     */
    private static final long serialVersionUID = 8405841078556036608L;

    /**
     * The string separating elements of an endpoint address.
     */
    public static final String ADDRESS_SEPARATOR = "/";

    /**
     * The name associated with the content.
     */
    public static final String CONTENT = "content";
    /**
     * The name associated with the elements of the source endpoint.
     */
    public static final String SOURCE_ELEMENT = "source-element";
    /**
     * The name associated with the complete destination(s). The first value is the current destination and is always
     * the {@link #DESTINATION_ELEMENT} values joined by the {@link #ADDRESS_SEPARATOR}.
     */
    public static final String COMPLETE_DESTINATION = "destination-complete";
    /**
     * The name associated with the elements of the current (first) destination, which are always in sync with the
     * first value of {@link #COMPLETE_DESTINATION}.
     */
    public static final String DESTINATION_ELEMENT = "destination-element";

    /**
     * The keys which have special meanings in the wave and are not part of actual content.
     */
    @SuppressWarnings("hiding")
    protected static final String[] specialKeys = {EVENT_TYPE_PARAMETER_NAME, SOURCE_ELEMENT, COMPLETE_DESTINATION,
            DESTINATION_ELEMENT};

    /**
     * Creates an agent wave with <b>no</b> destination, with <b>no</b> content.
     */
    public AgentWave() {
        super(AgentEventType.AGENT_WAVE);
    }

    /**
     * Creates an agent wave with <b>no</b> destination.
     * <p>
     * A <i>complete</i> destination will be added by assembling the elements of the destination..
     * <p>
     * This is used for MPI support.
     *
     * @param content - the content of the wave.
     */
    public AgentWave(String content) {
        super(AgentEventType.AGENT_WAVE);
        try {
            // is this a serialized content?
            MultiValueMap contentMap = MultiValueMap.fromSerializedString(content);
            for (String key : contentMap.getKeys())
                addAll(key, contentMap.getValues(key));
        } catch (Exception e) {
            // not a serialized content
            add(CONTENT, content);
        }
    }

    /**
     * Creates an agent wave with a <b>single</b> destination.
     * <p>
     * A <i>complete</i> destination will be added by assembling the elements of the destination.
     * <p>
     * The <code>content</code> argument may be a serialized form produced by {@link #getSerializedContent()} and, if
     * so, the content will be unpacked accordingly.
     *
     * @param content             - the content of the wave, that can be the result of previous serialization.
     * @param destinationRoot     - the first element of the destination endpoint.
     * @param destinationElements - other elements of the destination endpoint.
     */
    public AgentWave(String content, String destinationRoot, String... destinationElements) {
        super(AgentEventType.AGENT_WAVE);
        if (content != null)
            try {
                // is this a serialized content?
                MultiValueMap contentMap = MultiValueMap.fromSerializedString(content);
                for (String key : contentMap.getKeys())
                    addAll(key, contentMap.getValues(key));
            } catch (Exception e) {
                // not a serialized content
                add(CONTENT, content);
            }

        // if the serialization already contained destination data, it will be lost.
        resetDestination(destinationRoot, destinationElements != null ? destinationElements : new String[]{});
    }

    /**
     * Appends elements to the list of source endpoint elements.
     *
     * @param sourceElements - endpoint elements to add.
     * @return the wave itself.
     */
    public AgentWave addSourceElements(String... sourceElements) {
        if (sourceElements == null)
            throw new IllegalArgumentException("Argument is null");
        for (String elem : sourceElements)
            if (elem.length() > 0)
                add(SOURCE_ELEMENT, elem);
        return this;
    }

    /**
     * /** Insert an element at the beginning of the list of source endpoint elements.
     *
     * @param sourceElement - the element that will be the first source endpoint element.
     * @return the wave itself.
     */
    public AgentWave addSourceElementFirst(String sourceElement) {
        if (sourceElement == null)
            throw new IllegalArgumentException("Argument is null");
        addFirst(SOURCE_ELEMENT, sourceElement);
        return this;
    }

    /**
     * @return the first element of the source endpoint.
     */
    public String getFirstSource() {
        return getValue(SOURCE_ELEMENT);
    }

    /**
     * @return the complete source endpoint, obtained by joining the individual elements with the
     * {@link #ADDRESS_SEPARATOR}.
     */
    public String getCompleteSource() {
        return makePath(null, getSourceElements());
    }

    /**
     * @return an array containing all elements of the source.
     */
    public String[] getSourceElements() {
        return getValues(SOURCE_ELEMENT).toArray(new String[0]);
    }

    /**
     * For a multicast wave, only the first (current) destination is returned; see {@link #getCompleteDestinations()}
     * for all destinations.
     *
     * @return the first (current) complete destination endpoint, or <code>null</code> if the wave has no destination.
     */
    public String getCompleteDestination() {
        return getValue(COMPLETE_DESTINATION);
    }

    /**
     * @return the next element in the list of (remaining) destination endpoint elements.
     */
    public String getFirstDestinationElement() {
        return getValue(DESTINATION_ELEMENT);
    }

    /**
     * @return an array containing all the (remaining) elements of the current destination.
     */
    public String[] getDestinationElements() {
        return getValues(DESTINATION_ELEMENT).toArray(new String[0]);
    }

    /**
     * Insert new elements of the destination endpoint, after existing elements.
     * <p>
     * The first (current) complete destination is then updated with {@link #recomputeCompleteDestination()}; any other
     * destinations of a multicast wave are not changed.
     *
     * @param destinationElements - the elements to insert.
     * @return the wave itself.
     */
    public AgentWave appendDestination(String... destinationElements) {
        if (destinationElements == null)
            throw new IllegalArgumentException("Argument is null");
        addAll(DESTINATION_ELEMENT, Arrays.asList(destinationElements));
        return recomputeCompleteDestination();
    }

    /**
     * Insert a new element of the destination endpoint, before existing elements.
     * <p>
     * The first (current) complete destination is then updated with {@link #recomputeCompleteDestination()}; any other
     * destinations of a multicast wave are not changed.
     *
     * @param destinationElement - the element to insert.
     * @return the wave itself.
     */
    public AgentWave prependDestination(String destinationElement) {
        addFirst(DESTINATION_ELEMENT, destinationElement);
        return recomputeCompleteDestination();
    }

    /**
     * Clears all destinations and destinations elements, and sets a new destination, both in <i>complete</i> form and
     * as the list of elements.
     * <p>
     * For a multicast wave, all the complete destinations are removed, so the wave has a single destination
     * afterwards.
     *
     * @param destinationRoot     - the first element of the destination endpoint.
     * @param destinationElements - other elements of the destination endpoint.
     * @return the wave itself.
     */
    public AgentWave resetDestination(String destinationRoot, String... destinationElements) {
        if (isSet(DESTINATION_ELEMENT))
            removeKey(DESTINATION_ELEMENT);
        if (isSet(COMPLETE_DESTINATION))
            removeKey(COMPLETE_DESTINATION);
        if (destinationRoot != null)
            add(DESTINATION_ELEMENT, destinationRoot);
        addAll(DESTINATION_ELEMENT, Arrays.asList(destinationElements));
        return recomputeCompleteDestination();
    }

    /**
     * Rewrites the first (current) {@link #COMPLETE_DESTINATION} value with the assembly of the
     * {@link #DESTINATION_ELEMENT} values, made with {@link #makePath(String, String...)}. Any other destinations of a
     * multicast wave are not changed.
     * <p>
     * This keeps the destination elements in sync with the current destination, and it is called by all the methods
     * that change the destination elements. If the wave has no destination elements, the first complete destination
     * becomes an empty string.
     *
     * @return the wave itself.
     */
    public AgentWave recomputeCompleteDestination() {
        if (isSet(COMPLETE_DESTINATION))
            removeFirst(COMPLETE_DESTINATION);
        addFirst(COMPLETE_DESTINATION, makePath(null, getDestinationElements()));
        return this;
    }

    /**
     * Gets and removes the first element of the destination endpoint.
     * <p>
     * The first (current) complete destination is then updated with {@link #recomputeCompleteDestination()}, so that
     * it contains only the remaining elements (e.g. <code>"AgentB/pong"</code> becomes <code>"pong"</code>). Any other
     * destinations of a multicast wave are not changed.
     *
     * @return the next element in the list of (remaining) destination endpoint elements, which is also removed.
     */
    public String popDestinationElement() {
        String result = get(DESTINATION_ELEMENT);
        removeFirst(DESTINATION_ELEMENT);
        recomputeCompleteDestination();
        return result;
    }

    /**
     * Removes the first element in the list of destination endpoint elements.
     * <p>
     * As for {@link #popDestinationElement()}, the first (current) complete destination is then updated with
     * {@link #recomputeCompleteDestination()}, and any other destinations of a multicast wave are not changed.
     *
     * @return the wave itself.
     */
    public AgentWave removeFirstDestinationElement() {
        removeFirst(DESTINATION_ELEMENT);
        return recomputeCompleteDestination();
    }

    /**
     * @return the content of the wave.
     */
    public String getContent() {
        return getValue(CONTENT);
    }

    /**
     * @return all the keys in this {@link MultiValueMap} which are not realted to routing or agent event type. The
     * {@value #CONTENT} key is added as the first key.
     */
    public List<String> getContentElements() {
        List<String> result = new LinkedList<>(getKeys());
        for (String k : specialKeys)
            result.remove(k);
        result.remove(CONTENT);
        result.add(0, CONTENT);
        return result;
    }

    /**
     * Creates a {@link String} that represents the serialization of all of the waves <b>content</b> (the keys returned
     * by {@link #getContentElements()}). This string can be given to {@link #fromSerializedContent(String)} or to the
     * {@link #AgentWave(String, String, String...)} constructor.
     *
     * @return the {@link String} form of the content in this wave.
     */
    public String getSerializedContent() {
        List<String> keys = getContentElements();
        if (keys.size() <= 1 && CONTENT.equals(keys.get(0)) && getValues(CONTENT).size() == 1)
            // there is only one content element
            return get(CONTENT);
        MultiValueMap contentMap = new MultiValueMap();
        for (String key : getContentElements())
            contentMap.addAll(key, getValues(key));
        return contentMap.toSerializedString();
    }

    /**
     * Unimplemented.
     *
     * @param serializedContent
     * @return the wave itself.
     */
    @SuppressWarnings({"static-method"})
    public AgentWave fromSerializedContent(String serializedContent) {
        throw new UnsupportedOperationException("Not implemented");
    }

    /**
     * @return same as {@link #createReply(String)}, but without adding any content.
     */
    public AgentWave createReply() {
        return createReply(null);
    }

    /**
     * Creates an {@link AgentWave} based on the given content, reversing the source and destination elements of this
     * wave. Only values for the {@link #SOURCE_ELEMENT} and {@link #DESTINATION_ELEMENT} keys of this wave are
     * considered.
     *
     * @param content - the content to add to the wave (see {@link AgentWave#AgentWave(String, String, String...)}.
     * @return the new {@link AgentWave} to serve as a reply to this wave.
     */
    public AgentWave createReply(String content) {
        return ((AgentWave) new AgentWave(content).addAll(SOURCE_ELEMENT, getValues(DESTINATION_ELEMENT))
                .addAll(DESTINATION_ELEMENT, getValues(SOURCE_ELEMENT))).recomputeCompleteDestination();
    }

    /**
     * Produces an endpoint description by assembling the start of the address with the rest of the elements. They will
     * be separated by what is the value of the {@link #ADDRESS_SEPARATOR}.
     * <p>
     * Elements that are <code>null</code> will not be assembled in the path.
     * <p>
     * If the start is <code>null</code> the result will begin with a the first element.
     *
     * @param start    - start of the address. Special cases:
     *                 <ul>
     *                 <li><code>null</code> - the path will start with the first element.
     *                 <li>{@link #ADDRESS_SEPARATOR} - the path will start with {@value #ADDRESS_SEPARATOR}, followed by the
     *                 first element
     *                 </ul>
     * @param elements - other elements in the address
     * @return the resulting address.
     */
    public static String makePath(String start, String... elements) {
        String ret = (start != null) ? start : "";
        for (String elem : elements)
            if (elem != null && elem.length() > 0)
                ret += ret.length() > 0 ? ADDRESS_SEPARATOR + elem : elem;
        return ret;
    }

    /**
     * Splits an endpoint path into elements, using {@link #ADDRESS_SEPARATOR} as split separator.
     *
     * @param path - an endpoint path.
     * @return the elements of the path.
     */
    public static String[] pathToElements(String path) {
        return (path.startsWith(ADDRESS_SEPARATOR) ? path.substring(1) : path).split(ADDRESS_SEPARATOR);
    }

    /**
     * Concatenates a prefix and a path (uses an {@link #ADDRESS_SEPARATOR} to separate them if they don't contain one
     * already) and splits them by {@link #ADDRESS_SEPARATOR}.
     *
     * @param path   - an endpoint path.
     * @param prefix - another path.
     * @return the elements of the prefix and the path combined.
     */
    public static String[] pathToElementsPlus(String path, String prefix) {

        if (path.startsWith(ADDRESS_SEPARATOR) || prefix.endsWith(ADDRESS_SEPARATOR))
            return pathToElements(prefix + path);
        return pathToElements(prefix + ADDRESS_SEPARATOR + path);
    }

    /**
     * Splits a complete endpoint (a path) into its elements. This version also removes the specified prefix from the
     * path, so it will not be included in the returned elements.
     * <p>
     * The path is split by {@link #ADDRESS_SEPARATOR}.
     * <p>
     * If the path does not begin with the given prefix, the prefix will be ignored.
     *
     * @param path           - the endpoint description to split.
     * @param prefixToRemove - the prefix to remove from the endpoint.
     * @return the elements of the path, excluding the prefix.
     */
    public static String[] pathToElements(String path, String prefixToRemove) {
        String barePath = prefixToRemove != null && path.startsWith(prefixToRemove)
                ? path.substring(prefixToRemove.length())
                : path;
        return pathToElements(barePath);
    }

    /**
     * Splits a complete endpoint (a path) into its elements. This version allows the caller to specify a prefix, which
     * will be returned as the first element of the path, instead of being separated like the rest of the path.
     * <p>
     * The path is split by {@link #ADDRESS_SEPARATOR}.
     * <p>
     * If the path does not begin with the given prefix, the prefix will be ignored.
     *
     * @param path   - the endpoint description to split.
     * @param prefix - the prefix of the endpoint to consider as the first element.
     * @return the elements of the path, including the prefix.
     */
    public static String[] pathToElementsWith(String path, String prefix) {
        String[] elements = pathToElements(path, prefix);
        if (prefix == null || !path.startsWith(prefix))
            return elements;
        String[] ret = new String[elements.length + 1];
        ret[0] = prefix;
        for (int i = 0; i < elements.length; i++)
            ret[i + 1] = elements[i];
        return ret;
    }

    /**
     * Adds another destination to this wave, given as separate elements, making the wave a multicast wave if it
     * already had a destination.
     * <p>
     * If the wave has no destination yet, this behaves like {@link #resetDestination(String, String...)}: the new
     * destination becomes both the first complete destination and the destination elements of the wave.
     * <p>
     * Otherwise, the new complete destination (assembled with {@link #makePath(String, String...)}) is added at the end
     * of the {@link #COMPLETE_DESTINATION} values, and the {@link #DESTINATION_ELEMENT} values are not changed, as
     * they belong to the first (current) destination.
     * <p>
     * See also {@link #addDestination(String)}, for giving the destination as a complete endpoint.
     *
     * @param destination         - the first element of the new destination endpoint.
     * @param destinationElements - other elements of the new destination endpoint.
     * @return the wave itself.
     */
    public AgentWave addDestination(String destination, String... destinationElements) {
        if (!isSet(COMPLETE_DESTINATION))
            return resetDestination(destination, destinationElements);
        add(COMPLETE_DESTINATION, makePath(destination, destinationElements));
        return this;
    }

	/*public AgentWave addDestination(String completeDestination) {
		String[] elements = pathToElements(completeDestination);
		return addDestination(elements[0], Arrays.copyOfRange(elements, 1, elements.length));

	} */

    /**
     * Adds another destination to this wave, given as a complete endpoint (e.g. <code>"AgentB/pong"</code>), making
     * the wave a multicast wave if it already had a destination.
     * <p>
     * The endpoint is split into elements by {@link #pathToElements(String)}; the first element is the root of the
     * destination. The behaviour is then the same as for {@link #addDestination(String, String...)}: if the wave has
     * no destination yet, the new destination becomes both the first complete destination and the destination
     * elements of the wave; otherwise, it is only added at the end of the {@link #COMPLETE_DESTINATION} values.
     * <p>
     * As the endpoint is reassembled from its elements, a leading {@link #ADDRESS_SEPARATOR} is not kept (e.g.
     * <code>"/AgentB/pong"</code> is added as <code>"AgentB/pong"</code>).
     *
     * @param completeDestination - the complete destination endpoint.
     * @return the wave itself.
     */
    public AgentWave addDestination(String completeDestination) {
        String[] s = pathToElements(completeDestination);
        String destination = s[0];
        String[] destinationElements = Arrays.copyOfRange(s, 1, s.length);

        if (!isSet(COMPLETE_DESTINATION))
            return resetDestination(destination, destinationElements);
        add(COMPLETE_DESTINATION, makePath(destination, destinationElements));
        return this;
    }

    /**
     * Removes all complete destinations except the first (current) one, turning a multicast wave into a unicast
     * wave.
     * <p>
     * The {@link #DESTINATION_ELEMENT} values are not changed, as they belong to the first destination. A wave that is
     * not multicast (see {@link #isMulticast()}) is not changed.
     *
     * @return the wave itself.
     */
    public AgentWave removeOtherDestinations() {
        if (isMulticast()) {
            String first = getCompleteDestination();
            removeKey(COMPLETE_DESTINATION);
            add(COMPLETE_DESTINATION, first);
        }
        return this;
    }

    /**
     * Rotates the complete destinations of a multicast wave: the first (current) destination is moved to the end of
     * the list the given number of times, so that a following destination becomes the current destination.
     * <p>
     * For a wave with the destinations <code>[A, B, C]</code>, a rotation by 1 gives <code>[B, C, A]</code> and a
     * rotation by 2 gives <code>[C, A, B]</code>. The number of rotations is taken modulo the number of destinations,
     * so rotating by a multiple of it leaves the wave unchanged. A negative number of rotations has no effect. A wave
     * that is not multicast (see {@link #isMulticast()}) is not changed.
     * <p>
     * After a rotation, the {@link #DESTINATION_ELEMENT} values are rebuilt from the new current destination, using
     * {@link #pathToElements(String)}, so they stay in sync with it. As the first complete destination is always in sync
     * with the destination elements, a destination whose elements were already partly removed (e.g. by
     * {@link #popDestinationElement()}) is moved in the list with only its remaining elements.
     *
     * @param numberOfRotations - how many times the current destination is moved to the end of the list.
     * @return the wave itself.
     */
    public AgentWave rotateDestinations(int numberOfRotations) {
        if (!isMulticast())
            return this;
        List<String> destinations = getCompleteDestinations();
        int rotations = numberOfRotations % destinations.size();
        if (rotations <= 0)
            return this;
        List<String> rotated = new LinkedList<>(destinations.subList(rotations, destinations.size()));
        rotated.addAll(destinations.subList(0, rotations));
        removeKey(COMPLETE_DESTINATION);
        addAll(COMPLETE_DESTINATION, rotated);
        if (isSet(DESTINATION_ELEMENT))
            removeKey(DESTINATION_ELEMENT);
        addAll(DESTINATION_ELEMENT, Arrays.asList(pathToElements(rotated.get(0))));
        return this;
    }

    /**
     * Retrieves all the complete destinations of this wave (the values of {@link #COMPLETE_DESTINATION}), in order.
     * The first one is the current destination, which is always in sync with the {@link #DESTINATION_ELEMENT} values.
     * <p>
     * For a unicast wave, the list contains a single destination; for a wave with no destination, it is empty. To
     * get only the first destination, use {@link #getCompleteDestination()}.
     * <p>
     * The returned list is a copy: changing it does not change the wave.
     *
     * @return a {@link List} with the complete destinations.
     */
    public List<String> getCompleteDestinations() {
        return getValues(COMPLETE_DESTINATION);
    }

    /**
     * Checks whether this wave has more than one complete destination (see {@link #getCompleteDestinations()}).
     *
     * @return <code>true</code> if the wave has multiple destinations, <code>false</code> otherwise.
     */
    public boolean isMulticast() {
        return getValues(COMPLETE_DESTINATION).size() > 1;
    }

    /**
     * Creates a separate single-destination wave for each of the destinations of this wave, so that each destination
     * can be delivered independently (e.g. by a pylon delivering a multicast wave).
     * <p>
     * Each copy is made with {@link #clone()}, so it contains all the keys of this wave (content, source and any other
     * keys). The copy for the destination at position <code>i</code> (in the order given by
     * {@link #getCompleteDestinations()}) is then rotated by <code>i</code> with {@link #rotateDestinations(int)}, so
     * that this destination becomes its current destination, and all its other destinations are removed with
     * {@link #removeOtherDestinations()}. Therefore, the destination elements of each copy are in sync with its single
     * complete destination. The copies are independent of each other and of this wave, so removing the destination
     * elements of a copy (e.g. with {@link #removeFirstDestinationElement()}) does not affect the others.
     * <p>
     * If the wave is not multicast (see {@link #isMulticast()}), no copy is made and the returned list contains only
     * this wave.
     *
     * @return a {@link List} of single-destination {@link AgentWave} instances.
     */
    public List<AgentWave> splitByDestination() {
        List<AgentWave> result = new LinkedList<>();
        if (!isMulticast()) {
            result.add(this);
            return result;
        }
        int destinations = getCompleteDestinations().size();
        for (int i = 0; i < destinations; i++)
            result.add(clone().rotateDestinations(i).removeOtherDestinations());
        return result;
    }

    /**
     * Creates a copy of this wave, as an {@link AgentWave}, with all its keys and values (content, source,
     * destinations and any other keys).
     * <p>
     * The copy is built from the result of {@link MultiValueMap#clone()}, so the lists of values are copied and the
     * copy is independent of this wave, but the values themselves are not copied. The copy is not locked (see
     * {@link MultiValueMap#locked()}). The copy of a subclass of {@link AgentWave} is also an {@link AgentWave}.
     *
     * @return a new {@link AgentWave} with the same keys and values as this wave.
     */
    @Override
    public AgentWave clone() {
        Map<String, List<Object>> data = (Map<String, List<Object>>) super.clone();
        AgentWave copy = new AgentWave();
        for (Map.Entry<String, List<Object>> entry : data.entrySet())
            if (!entry.getKey().equals(EVENT_TYPE_PARAMETER_NAME))
                for (Object value : entry.getValue())
                    copy.addObject(entry.getKey(), value);
        return copy;
    }

}
