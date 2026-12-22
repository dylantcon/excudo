package com.excudo.core.smartcontent;

import org.junit.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.*;

/** Which icon a word gets, with the icon service's answers written in so it needs no network. */
public class IconSynonymsTest {

    /** What the service finds, by "set/query". */
    private static final Map<String, List<String>> FOUND = Map.of(
        "material-symbols/server", List.of("server-person", "server-person-outline"),
        "material-symbols/dns", List.of("dns-outline", "dns", "dns-rounded"),
        "mdi/server", List.of("server", "server-off"),
        "material-symbols/proxy", List.of("wifi-proxy"),
        "mdi/proxy", List.of("proxy"),
        "material-symbols/lock", List.of("lock-clock", "lock"),
        "material-symbols/person", List.of("person"),
        "material-symbols/groups", List.of("groups"),
        "material-symbols/interface", List.of(),
        "mdi/interface", List.of("network-interface-card"));

    private static List<String> search(String word, IconRepository.IconStyle style) throws Exception {
        IconRepository repository = new IconRepository(Files.createTempDirectory("icons").toString(), false) {
            @Override
            List<String> iconifyIds(String query, String set) {
                return FOUND.getOrDefault(set + "/" + query, List.of()).stream().map(n -> set + ":" + n).toList();
            }
        };
        return repository.searchIconify(word, QueryLemmatizer.lemmatize(word), 3, style).stream()
            .map(IconRepository.IconAsset::getResourceId).toList();
    }

    private static List<String> filled(String word) throws Exception {
        return search(word, IconRepository.IconStyle.FILLED);
    }

    @Test
    public void anEverydayWordGivesTheNameTheIconSetUses() {
        assertEquals(Optional.of("lock"), IconSynonyms.of(" Padlock "));
        assertEquals(Optional.of("search"), IconSynonyms.of("magnifying glass"));
        assertEquals(Optional.of("bug report"), IconSynonyms.of("bug"));
        assertEquals(Optional.empty(), IconSynonyms.of("lock"));
        assertEquals(Optional.empty(), IconSynonyms.of(null));
    }

    /** "server" gave server-person, an ID badge: any match in the first set beat everything else. */
    @Test
    public void aServerIsARackNotABadge() throws Exception {
        assertEquals(List.of("material-symbols:dns", "material-symbols:server-person"), filled("server"));
        assertEquals("plural too", "material-symbols:dns", filled("Servers").get(0));
        assertEquals("material-symbols:dns-outline", search("server", IconRepository.IconStyle.OUTLINE).get(0));
    }

    /** Its singular is an icon's name, which gave one person. */
    @Test
    public void peopleAreAGroup() throws Exception {
        assertEquals("material-symbols:groups", filled("people").get(0));
        assertEquals("material-symbols:person", filled("users").get(0));
    }

    @Test
    public void anExactNameInALaterSetBeatsALooseOneInTheFirst() throws Exception {
        assertEquals(List.of("mdi:proxy", "material-symbols:wifi-proxy"), filled("proxy"));
    }

    @Test
    public void theFirstSetsOwnNameStillComesFirst() throws Exception {
        assertEquals(List.of("material-symbols:lock", "material-symbols:lock-clock"), filled("lock"));
        assertEquals("material-symbols:lock", filled("padlock").get(0));
    }

    @Test
    public void aLooseMatchIsBetterThanNothing() throws Exception {
        assertEquals(List.of("mdi:network-interface-card"), filled("interface"));
        assertEquals(List.of(), filled("zzz"));
    }

    @Test
    public void aNameNoIconHasGivesOneForItsWords() throws Exception {
        Map<String, List<String>> service = Map.of(
            "mdi/razor", List.of("razor-double-edge", "razor-single-edge"),
            "mdi/blade", List.of("saw-blade", "fuse-blade"),
            "material-symbols/coffee", List.of("coffee-maker", "coffee"),
            "mdi/mug", List.of("glass-mug"));
        IconRepository repository = new IconRepository(Files.createTempDirectory("icons").toString(), false) {
            @Override
            List<String> iconifyIds(String query, String set) {
                return service.getOrDefault(set + "/" + query, List.of()).stream().map(n -> set + ":" + n).toList();
            }

            @Override
            boolean canSearchService() {
                return true;
            }
        };
        assertEquals("mdi:razor-double-edge", best(repository, "razor blade"));
        assertEquals("material-symbols:coffee", best(repository, "coffee mug"));
        var none = repository.searchIcons("quux zzyzx", 1).getData().get();
        assertTrue(none.getIcons().isEmpty());
    }

    private static String best(IconRepository repository, String words) {
        var found = repository.searchIcons(words, 1).getData().get();
        assertTrue(words, found.isByWord());
        return found.getIcons().get(0).getResourceId();
    }
}
