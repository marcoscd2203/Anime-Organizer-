package com.animeorganizer.search

/**
 * Diccionario español → etiquetas del modelo, para buscar sin internet.
 * Las claves van en minúsculas y sin tildes; "a|b" significa "cualquiera de las dos".
 * Lo que no está acá se traduce por internet (si hay conexión).
 */
internal object Dictionary {

    /** Colores (masculino singular, sin tildes). */
    val COLORS: Map<String, String> = mapOf(
        "rojo" to "red", "colorado" to "red", "carmesi" to "red", "escarlata" to "red", "bordo" to "red",
        "azul" to "blue", "celeste" to "light_blue", "turquesa" to "aqua", "aguamarina" to "aqua", "cian" to "aqua",
        "verde" to "green", "amarillo" to "yellow", "rosa" to "pink", "rosado" to "pink", "fucsia" to "pink",
        "morado" to "purple", "violeta" to "purple", "lila" to "purple", "purpura" to "purple",
        "naranja" to "orange", "anaranjado" to "orange", "negro" to "black", "blanco" to "white",
        "gris" to "grey", "plateado" to "grey", "plata" to "grey", "marron" to "brown", "cafe" to "brown",
        "castano" to "brown", "chocolate" to "brown", "rubio" to "blonde", "dorado" to "blonde", "oro" to "blonde",
        "multicolor" to "multicolored", "bicolor" to "two-tone", "degradado" to "gradient",
        // En inglés también, para "pelo pink" o etiquetas mezcladas.
        "red" to "red", "blue" to "blue", "green" to "green", "yellow" to "yellow", "pink" to "pink",
        "purple" to "purple", "orange" to "orange", "black" to "black", "white" to "white", "grey" to "grey",
        "gray" to "grey", "brown" to "brown", "blonde" to "blonde", "blond" to "blonde", "aqua" to "aqua",
        "silver" to "grey",
    )

    /** Partes del cuerpo y prendas que se combinan con un color ("pelo rosa" → pink_hair). */
    val COLORABLE: Map<String, String> = mapOf(
        "pelo" to "hair", "cabello" to "hair", "melena" to "hair", "hair" to "hair",
        "ojo" to "eyes", "ojos" to "eyes", "mirada" to "eyes", "eyes" to "eyes",
        "piel" to "skin", "labio" to "lips", "labios" to "lips",
        "vestido" to "dress", "falda" to "skirt", "pollera" to "skirt", "camisa" to "shirt", "remera" to "shirt",
        "camiseta" to "shirt", "mono" to "bow", "mono de pelo" to "bow", "lazo" to "bow", "corbata" to "necktie",
        "bufanda" to "scarf", "chaqueta" to "jacket", "campera" to "jacket", "chamarra" to "jacket",
        "kimono" to "kimono", "bikini" to "bikini", "sudadera" to "hoodie", "buzo" to "hoodie", "canguro" to "hoodie",
        "guante" to "gloves", "guantes" to "gloves", "media" to "thighhighs", "medias" to "thighhighs",
        "zapato" to "footwear", "zapatos" to "footwear", "zapatillas" to "footwear", "calzado" to "footwear",
        "cinta" to "ribbon", "liston" to "ribbon", "paraguas" to "umbrella", "sombrilla" to "umbrella",
        "flor" to "flower", "flores" to "flower", "fondo" to "background", "cielo" to "sky",
        "sueter" to "sweater", "jersey" to "sweater", "abrigo" to "coat", "capa" to "cape",
        "gorro" to "headwear", "sombrero" to "headwear", "diadema" to "hairband", "vincha" to "hairband",
        "pantimedias" to "pantyhose", "short" to "shorts", "shorts" to "shorts", "pantalon" to "pants",
        "pantalones" to "pants", "leotardo" to "leotard", "calcetines" to "socks", "soquetes" to "socks",
        "panuelo" to "neckerchief", "pajarita" to "bowtie", "mono de cuello" to "bowtie", "delantal" to "apron",
        "rosa flor" to "rose",
    )

    /** Palabras y frases sueltas. */
    val WORDS: Map<String, String> = mapOf(
        // Personas
        "chica" to "1girl", "nina" to "1girl", "mujer" to "1girl", "muchacha" to "1girl", "joven" to "1girl|1boy",
        "girl" to "1girl", "woman" to "1girl", "chico" to "1boy", "nino" to "1boy", "hombre" to "1boy",
        "muchacho" to "1boy", "boy" to "1boy", "man" to "1boy", "chicas" to "multiple_girls",
        "varias chicas" to "multiple_girls", "dos chicas" to "2girls", "chicos" to "multiple_boys",
        "sola" to "solo", "solo" to "solo", "pareja" to "1boy", "grupo" to "multiple_girls|multiple_boys",
        "sin personas" to "no_humans", "paisaje" to "scenery|no_humans", "escenario" to "scenery",
        // Pelo
        "pelo largo" to "long_hair", "cabello largo" to "long_hair", "pelo muy largo" to "very_long_hair",
        "pelo corto" to "short_hair", "cabello corto" to "short_hair", "melena corta" to "short_hair",
        "pelo mediano" to "medium_hair", "coletas" to "twintails", "dos coletas" to "twintails",
        "colitas" to "twintails", "coleta" to "ponytail", "cola de caballo" to "ponytail", "trenza" to "braid",
        "trenzas" to "braid", "rodete" to "hair_bun", "mono de pelo alto" to "hair_bun", "chongo" to "hair_bun",
        "flequillo" to "bangs", "fleco" to "bangs", "pelirroja" to "red_hair", "pelirrojo" to "red_hair",
        "rubia" to "blonde_hair", "rubio" to "blonde_hair", "peliblanca" to "white_hair",
        "pelinegra" to "black_hair", "pelirosa" to "pink_hair", "pelo rizado" to "curly_hair",
        "pelo ondulado" to "wavy_hair", "rulos" to "curly_hair", "taladros" to "drill_hair",
        "tirabuzones" to "drill_hair", "mechon" to "ahoge", "antena" to "ahoge",
        "heterocromia" to "heterochromia", "ojos de distinto color" to "heterochromia",
        // Rasgos fantásticos
        "orejas de gato" to "cat_ears", "orejas gatunas" to "cat_ears", "cola de gato" to "cat_tail",
        "orejas de zorro" to "fox_ears", "cola de zorro" to "fox_tail", "orejas de perro" to "dog_ears",
        "orejas de lobo" to "wolf_ears", "orejas de conejo" to "rabbit_ears", "orejas de animal" to "animal_ears",
        "neko" to "cat_ears", "kemonomimi" to "animal_ears", "orejas puntiagudas" to "pointy_ears",
        "elfa" to "elf|pointy_ears", "elfo" to "elf|pointy_ears", "alas" to "wings", "aureola" to "halo",
        "halo" to "halo", "angel" to "angel|halo", "cuernos" to "horns", "cola" to "tail", "colmillos" to "fangs",
        "vampira" to "vampire", "vampiro" to "vampire", "demonio" to "demon_girl|horns", "bruja" to "witch|witch_hat",
        "sombrero de bruja" to "witch_hat", "sirena" to "mermaid", "robot" to "robot|mecha", "mecha" to "mecha",
        "monstruo" to "monster", "fantasma" to "ghost", "dragon" to "dragon", "zombi" to "zombie",
        // Cara y expresión
        "sonrisa" to "smile", "sonriendo" to "smile", "sonriente" to "smile", "riendo" to "laughing|:d",
        "feliz" to "smile", "contenta" to "smile", "llorando" to "crying|tears", "lagrimas" to "tears",
        "triste" to "sad|tears", "enojada" to "angry", "enojado" to "angry", "enfadada" to "angry",
        "sonrojada" to "blush", "sonrojo" to "blush", "sonrojado" to "blush", "avergonzada" to "embarrassed|blush",
        "timida" to "blush", "sorprendida" to "surprised", "asustada" to "scared", "seria" to "expressionless",
        "guino" to "one_eye_closed", "guinando" to "one_eye_closed", "ojos cerrados" to "closed_eyes",
        "boca abierta" to "open_mouth", "lengua afuera" to "tongue_out", "puchero" to "pout",
        "mirando al espectador" to "looking_at_viewer", "mirando a camara" to "looking_at_viewer",
        "de espaldas" to "from_behind", "desde arriba" to "from_above", "desde abajo" to "from_below",
        "primer plano" to "close-up|portrait", "retrato" to "portrait|upper_body", "cuerpo entero" to "full_body",
        "medio cuerpo" to "upper_body|cowboy_shot", "gotas de sudor" to "sweat", "sudor" to "sweat",
        "dormida" to "sleeping", "durmiendo" to "sleeping", "beso" to "kiss", "besandose" to "kiss",
        "abrazo" to "hug", "abrazando" to "hug", "de la mano" to "holding_hands", "corazon" to "heart",
        "selfi" to "selfie", "selfie" to "selfie", "signo de paz" to "v", "haciendo la v" to "v",
        "saludando" to "waving", "senalando" to "pointing", "pulgar arriba" to "thumbs_up",
        // Pose y acción
        "sentada" to "sitting", "sentado" to "sitting", "parada" to "standing", "de pie" to "standing",
        "acostada" to "lying", "tumbada" to "lying", "recostada" to "lying", "arrodillada" to "kneeling",
        "corriendo" to "running", "caminando" to "walking", "saltando" to "jumping", "bailando" to "dancing",
        "cantando" to "singing|microphone", "comiendo" to "eating", "leyendo" to "reading|book", "bebiendo" to "drinking",
        "cocinando" to "cooking", "volando" to "flying", "nadando" to "swimming", "peleando" to "fighting",
        "jugando" to "playing_games|game_controller", "tocando la guitarra" to "playing_instrument|guitar",
        // Ropa
        "uniforme escolar" to "school_uniform|serafuku", "uniforme" to "school_uniform|uniform",
        "marinera" to "serafuku", "traje de marinero" to "serafuku|sailor_collar", "traje de bano" to "swimsuit|bikini",
        "malla" to "swimsuit|bikini", "banador" to "swimsuit", "vestido de novia" to "wedding_dress",
        "vestido chino" to "china_dress", "maid" to "maid", "sirvienta" to "maid", "mucama" to "maid",
        "enfermera" to "nurse", "monja" to "nun", "policia" to "police", "militar" to "military_uniform",
        "traje" to "suit|formal", "smoking" to "tuxedo", "kimono" to "kimono", "yukata" to "yukata",
        "pijama" to "pajamas", "ropa interior" to "underwear|panties|bra", "bragas" to "panties",
        "calzones" to "panties", "bombacha" to "panties", "sujetador" to "bra", "corpino" to "bra",
        "vestido" to "dress", "falda" to "skirt", "pollera" to "skirt", "minifalda" to "miniskirt",
        "falda plisada" to "pleated_skirt", "camisa" to "shirt", "remera" to "shirt|t-shirt", "camiseta" to "shirt|t-shirt",
        "sudadera" to "hoodie", "buzo" to "hoodie", "chaqueta" to "jacket", "campera" to "jacket",
        "abrigo" to "coat", "sueter" to "sweater", "jersey" to "sweater", "capa" to "cape", "armadura" to "armor",
        "casco" to "helmet", "mascara" to "mask", "barbijo" to "mouth_mask", "cubrebocas" to "mouth_mask",
        "parche" to "eyepatch", "vendas" to "bandages", "tatuaje" to "tattoo", "cicatriz" to "scar",
        "gafas" to "glasses", "lentes" to "glasses", "anteojos" to "glasses", "gafas de sol" to "sunglasses",
        "lentes de sol" to "sunglasses", "auriculares" to "headphones", "audifonos" to "headphones",
        "cascos" to "headphones", "headset" to "headset", "sombrero" to "hat", "gorro" to "hat",
        "gorra" to "baseball_cap", "boina" to "beret", "capucha" to "hood", "corona" to "crown",
        "tiara" to "tiara", "velo" to "veil", "collar" to "necklace|choker", "gargantilla" to "choker",
        "aros" to "earrings", "aretes" to "earrings", "pendientes" to "earrings", "joyas" to "jewelry",
        "lazo" to "bow", "mono" to "bow", "cinta" to "ribbon", "cinta de pelo" to "hair_ribbon",
        "adorno de pelo" to "hair_ornament", "hebilla" to "hairclip", "flor en el pelo" to "hair_flower",
        "corbata" to "necktie", "bufanda" to "scarf", "guantes" to "gloves", "medias" to "thighhighs",
        "medias largas" to "thighhighs", "pantimedias" to "pantyhose", "calcetines" to "socks",
        "botas" to "boots", "zapatillas" to "sneakers|shoes", "tacones" to "high_heels", "sandalias" to "sandals",
        "descalza" to "barefoot", "descalzo" to "barefoot", "pies" to "feet", "short" to "shorts",
        "pantalon" to "pants", "pantalones" to "pants", "vaqueros" to "jeans|denim", "jeans" to "jeans|denim",
        "delantal" to "apron", "mangas largas" to "long_sleeves", "mangas cortas" to "short_sleeves",
        "sin mangas" to "sleeveless", "hombros descubiertos" to "bare_shoulders|off_shoulder",
        "volados" to "frills", "volantes" to "frills", "encaje" to "lace", "lolita" to "lolita_fashion",
        "gotica" to "gothic_lolita|gothic", "mochila" to "backpack", "bolso" to "bag", "cartera" to "bag",
        // Desnudo y similares (solo si se busca)
        "desnuda" to "nude", "desnudo" to "nude", "desnudez" to "nude", "en topless" to "topless",
        "transparente" to "see-through", "mojada" to "wet", "mojado" to "wet",
        "nsfw" to "explicit|questionable", "explicito" to "explicit", "sensible" to "sensitive",
        "sfw" to "general", "apto para todos" to "general",
        // Objetos
        "paraguas" to "umbrella", "sombrilla" to "parasol|umbrella", "espada" to "sword", "katana" to "katana",
        "cuchillo" to "knife", "daga" to "dagger", "lanza" to "spear", "escudo" to "shield", "hacha" to "axe",
        "guadana" to "scythe", "arco" to "bow_(weapon)", "flecha" to "arrow_(projectile)", "pistola" to "gun|handgun",
        "arma" to "weapon", "armas" to "weapon", "rifle" to "rifle", "baculo" to "staff", "varita" to "wand",
        "libro" to "book", "telefono" to "phone|cellphone|smartphone", "celular" to "cellphone|smartphone|phone",
        "movil" to "cellphone|smartphone", "camara" to "camera", "microfono" to "microphone", "guitarra" to "guitar",
        "piano" to "piano", "violin" to "violin", "computadora" to "computer|laptop", "ordenador" to "computer|laptop",
        "control" to "game_controller", "mando" to "game_controller", "taza" to "cup", "vaso" to "cup",
        "te" to "tea", "cafe" to "coffee", "comida" to "food", "pastel" to "cake", "torta" to "cake",
        "helado" to "ice_cream", "caramelo" to "candy", "chocolate" to "chocolate", "pan" to "bread",
        "fruta" to "fruit", "manzana" to "apple", "frutilla" to "strawberry", "fresa" to "strawberry",
        "sandia" to "watermelon", "peluche" to "stuffed_toy|teddy_bear", "oso de peluche" to "teddy_bear",
        "muneca" to "doll", "abanico" to "folding_fan|hand_fan", "linterna" to "lantern", "farol" to "lantern",
        "vela" to "candle", "espejo" to "mirror", "cama" to "bed", "almohada" to "pillow", "sofa" to "couch",
        "silla" to "chair", "escritorio" to "desk", "ventana" to "window", "auto" to "car", "coche" to "car",
        "carro" to "car", "moto" to "motorcycle", "motocicleta" to "motorcycle", "tren" to "train",
        "bicicleta" to "bicycle", "avion" to "airplane", "barco" to "ship|boat", "cadena" to "chain",
        "esposas" to "handcuffs", "correa" to "leash", "toalla" to "towel",
        // Animales
        "gato" to "cat", "gatos" to "cat", "perro" to "dog", "perros" to "dog", "conejo" to "rabbit",
        "pajaro" to "bird", "ave" to "bird", "pez" to "fish", "peces" to "fish", "mariposa" to "butterfly",
        "zorro" to "fox", "lobo" to "wolf", "caballo" to "horse", "oso" to "bear", "pokemon" to "pokemon_(creature)",
        // Lugares y ambiente
        "playa" to "beach", "mar" to "ocean", "oceano" to "ocean", "agua" to "water", "piscina" to "pool",
        "pileta" to "pool", "bano" to "bath|bathroom", "banera" to "bathtub", "aguas termales" to "onsen",
        "ciudad" to "city|cityscape", "calle" to "street|road", "callejon" to "alley", "azotea" to "rooftop",
        "terraza" to "rooftop", "bosque" to "forest", "arbol" to "tree", "arboles" to "tree", "pasto" to "grass",
        "cesped" to "grass", "hierba" to "grass", "campo" to "field", "montana" to "mountain", "rio" to "river",
        "lago" to "lake", "escuela" to "school", "aula" to "classroom", "salon de clases" to "classroom",
        "dormitorio" to "bedroom", "habitacion" to "bedroom", "cocina" to "kitchen", "santuario" to "shrine",
        "torii" to "torii", "iglesia" to "church", "castillo" to "castle", "ruinas" to "ruins", "espacio" to "space",
        "planeta" to "planet", "estrellas" to "star_(sky)|starry_sky", "cielo estrellado" to "starry_sky",
        "luna" to "moon", "sol" to "sun|sunlight", "nubes" to "cloud", "nube" to "cloud", "arcoiris" to "rainbow",
        "dentro" to "indoors", "interior" to "indoors", "afuera" to "outdoors", "exterior" to "outdoors",
        "aire libre" to "outdoors",
        // Clima y hora
        "lluvia" to "rain", "lloviendo" to "rain", "nieve" to "snow", "nevando" to "snow", "copos de nieve" to "snowflakes",
        "noche" to "night", "de noche" to "night", "dia" to "day", "de dia" to "day", "atardecer" to "sunset",
        "puesta de sol" to "sunset", "amanecer" to "sunrise", "fuego" to "fire", "rayo" to "lightning",
        "explosion" to "explosion", "humo" to "smoke", "sangre" to "blood", "magia" to "magic",
        "circulo magico" to "magic_circle", "brillos" to "sparkle", "petalos" to "petals",
        "flores de cerezo" to "cherry_blossoms", "sakura" to "cherry_blossoms", "cerezos" to "cherry_blossoms",
        "hojas" to "leaf", "otono" to "autumn_leaves|autumn", "verano" to "summer", "invierno" to "winter|snow",
        "primavera" to "spring_(season)|cherry_blossoms", "navidad" to "christmas|santa_hat",
        "gorro de navidad" to "santa_hat", "halloween" to "halloween", "san valentin" to "valentine",
        "ano nuevo" to "new_year", "reflejo" to "reflection", "silueta" to "silhouette", "brillante" to "glowing",
        // Estilo
        "blanco y negro" to "monochrome|greyscale", "escala de grises" to "greyscale", "boceto" to "sketch",
        "dibujo a lapiz" to "sketch|traditional_media", "comic" to "comic", "historieta" to "comic",
        "manga" to "comic|monochrome", "chibi" to "chibi", "realista" to "realistic", "cosplay" to "cosplay",
        "texto" to "text_focus|speech_bubble", "globo de dialogo" to "speech_bubble",
        "meme" to "meme", "fondo simple" to "simple_background", "fondo blanco" to "white_background",
        "pechos grandes" to "large_breasts", "pechos pequenos" to "small_breasts", "muslos" to "thighs",
        "yuri" to "yuri", "yaoi" to "yaoi",
    )

    /** Palabras que no aportan nada a la búsqueda. */
    val STOPWORDS: Set<String> = setOf(
        "de", "del", "la", "el", "los", "las", "un", "una", "unos", "unas", "y", "e", "o", "u", "en", "con",
        "que", "al", "a", "por", "para", "su", "sus", "muy", "mas", "lo", "le", "les", "se", "es", "esta",
        "estan", "tiene", "tienen", "lleva", "llevando", "usando", "usa", "viste", "vestida", "vestido de",
        "imagen", "imagenes", "foto", "fotos", "dibujo", "dibujos", "fanart", "personaje", "busca", "buscar",
        "quiero", "mostrame", "muestrame", "como", "tipo", "algo", "color", "colores", "medio", "bien",
        "the", "a", "an", "of", "with", "and", "in", "on", "at", "to", "wearing", "her", "his", "their",
        "image", "picture", "pic", "character", "is", "are", "has", "having",
    )

    /** "sin X" o "no X": la etiqueta no tiene que estar. */
    val NEGATIONS: Set<String> = setOf("sin", "no", "without", "excepto", "menos")

    /** Palabras comunes que no se toman como nombre de personaje si están solas. */
    val NOT_NAMES: Set<String> = STOPWORDS + COLORS.keys + setOf(
        "girl", "boy", "chica", "chico", "red", "blue", "black", "white", "pink", "green", "dark", "light",
        "little", "big", "small", "old", "new", "young", "cute", "best", "san", "chan", "kun", "sama",
    )
}
