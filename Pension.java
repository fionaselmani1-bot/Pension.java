import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.DoubleUnaryOperator;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

public class Pension extends JFrame {

    static final int LIFE_EXPECTANCY = 80;
    static final double MIN_CONTRIBUTION = 10.0;
    static final double MAX_CONTRIBUTION = 30.0;
    static final double RETIREMENT_RETURN = 3.0;
    static final double CRISIS_PROBABILITY = 0.16;
    static final int CRISIS_FREE_YEARS = 2;
    static final double MIN_RETURN_FLOOR = -0.35;

    static final double DEFAULT_INFLATION = 3.0;
    static final double FUND_FEE_PERCENT = 0.35;
    static final double BASIC_STATE_PENSION = 150.0;
    static final int MONTE_CARLO_RUNS = 1000;
    static final double UNIT_PRICE_NOW = 1.98;
    static final double MIN_YEARLY_INCREASE = 0.02;
    static final double MAX_YEARLY_INCREASE = 0.15;
    static final double MAX_INFLATION = 15.0;

    static final double[] TAX_THRESHOLDS = {250.0, 450.0};
    static final double[] TAX_RATES = {0.0, 8.0, 10.0};

    static final int BALANCED_INDEX = 1;

    private static final String USERS_FILE = "users.txt";
    private static final String PROFILES_FILE = "profiles.csv";
    private static final int PBKDF2_ITERATIONS = 120_000;

    private static final Color BG_APP = new Color(241, 245, 249);
    private static final Color BG_CARD = Color.WHITE;
    private static final Color PRIMARY = new Color(15, 23, 42);
    private static final Color ACCENT = new Color(37, 99, 235);
    private static final Color ACCENT_GREEN = new Color(5, 150, 105);
    private static final Color ACCENT_RED = new Color(220, 38, 38);
    private static final Color BORDER_COLOR = new Color(203, 213, 225);

    private static final List<UserAccount> accounts = new ArrayList<>();
    private static final List<PersonProfile> allProfiles = new ArrayList<>();

    static class UserAccount {
        final String username;
        final String contact;
        final String salt;
        final String hash;

        UserAccount(String username, String contact, String salt, String hash) {
            this.username = username;
            this.contact = contact;
            this.salt = salt;
            this.hash = hash;
        }

        static UserAccount create(String username, String contact, String password) {
            String salt = newSalt();
            return new UserAccount(username, contact, salt, hashPassword(password, salt));
        }

        boolean checkPassword(String password) {
            return MessageDigest.isEqual(
                    hashPassword(password, salt).getBytes(StandardCharsets.UTF_8),
                    hash.getBytes(StandardCharsets.UTF_8));
        }
    }

    static class PersonProfile {
        final String owner;
        String name;
        double salary;
        int currentAge;
        int retirementAge;
        double startSavings;
        double contributionPercent;
        double salaryGrowth;
        double customReturnPercent;
        boolean constantInflation;
        double inflationPercent;

        PersonProfile(String owner, String name, double salary, int currentAge, int retirementAge,
                      double startSavings, double contributionPercent, double salaryGrowth,
                      double customReturnPercent, boolean constantInflation) {
            this(owner, name, salary, currentAge, retirementAge, startSavings, contributionPercent, salaryGrowth,
                    customReturnPercent, constantInflation, DEFAULT_INFLATION);
        }

        PersonProfile(String owner, String name, double salary, int currentAge, int retirementAge,
                      double startSavings, double contributionPercent, double salaryGrowth,
                      double customReturnPercent, boolean constantInflation, double inflationPercent) {
            this.owner = owner;
            this.name = name;
            this.salary = salary;
            this.currentAge = currentAge;
            this.retirementAge = retirementAge;
            this.startSavings = startSavings;
            this.contributionPercent = contributionPercent;
            this.salaryGrowth = salaryGrowth;
            this.customReturnPercent = customReturnPercent;
            this.constantInflation = constantInflation;
            this.inflationPercent = inflationPercent;
        }

        long seed() {
            return (owner + "|" + name).hashCode() * 31L + currentAge * 1009L;
        }
    }

    static class YearRow {
        int year;
        int age;
        double salary;
        double paidThisYear;
        boolean crisisYear;
        double[] balances;
        double[] realBalances;

        YearRow(int year, int age, double salary, double paidThisYear, boolean crisisYear, int scenarioCount) {
            this.year = year;
            this.age = age;
            this.salary = salary;
            this.paidThisYear = paidThisYear;
            this.crisisYear = crisisYear;
            this.balances = new double[scenarioCount];
            this.realBalances = new double[scenarioCount];
        }
    }

    static class Scenario {
        final String name;
        final double contributionPercent;
        final double annualReturn;
        final double salaryGrowth;
        final double crisisDropPercent;
        final double volatilityPercent;

        double finalBalance;
        double totalInvested;
        double interestEarned;
        double realValue;
        double realReturn;
        double grossMonthlyPension;
        double monthlyTax;
        double monthlyPension;
        double realGrossPension;
        double realMonthlyTax;
        double realMonthlyPension;
        int crisisCount;
        double growthFactor = 1.0;

        Scenario(String name, double contributionPercent, double annualReturn,
                 double salaryGrowth, double crisisDropPercent, double volatilityPercent) {
            this.name = name;
            this.contributionPercent = contributionPercent;
            this.annualReturn = annualReturn;
            this.salaryGrowth = salaryGrowth;
            this.crisisDropPercent = crisisDropPercent;
            this.volatilityPercent = volatilityPercent;
        }
    }

    static Scenario[] makeScenarios(PersonProfile p) {
        return new Scenario[]{
                new Scenario("Konservator", p.contributionPercent, 3.5, p.salaryGrowth, 3.5, 2.0),
                new Scenario("Balancuar", p.contributionPercent, 5.5, p.salaryGrowth, 10.0, 6.0),
                new Scenario("Dinamik", p.contributionPercent, 7.5, p.salaryGrowth, 20.0, 12.0),
                new Scenario("I personalizuar", p.contributionPercent, p.customReturnPercent, p.salaryGrowth, 12.0, 7.0)
        };
    }

    static double monthlyPensionTax(double grossMonthly) {
        double tax = 0.0;
        double lower = 0.0;
        for (int i = 0; i < TAX_RATES.length; i++) {
            double upper = i < TAX_THRESHOLDS.length ? TAX_THRESHOLDS[i] : Double.MAX_VALUE;
            if (grossMonthly > lower) {
                tax += (Math.min(grossMonthly, upper) - lower) * TAX_RATES[i] / 100.0;
            }
            lower = upper;
        }
        return tax;
    }

    static double grossFromNet(double net) {
        return solve(x -> x - monthlyPensionTax(x), net, 0.0, net * 2.0 + 100.0);
    }

    private final List<PersonProfile> people = new ArrayList<>();
    private int selectedPersonIndex = -1;
    private final UserAccount loggedInUser;

    private final JTextField txtName = new JTextField("", 12);
    private final JTextField txtSalary = new JTextField("", 8);
    private final JTextField txtAge = new JTextField("", 5);
    private final JTextField txtRetAge = new JTextField("", 5);
    private final JTextField txtSavings = new JTextField("", 8);
    private final JTextField txtContrib = new JTextField("", 5);
    private final JTextField txtSalaryGrowth = new JTextField("", 5);
    private final JTextField txtCustomReturn = new JTextField("", 5);
    private final JTextField txtInflation = new JTextField("", 5);
    private final JCheckBox chkBasicPension = new JCheckBox(
            "Shto pensionin bazë shtetëror (" + (int) BASIC_STATE_PENSION + " EUR/muaj)");
    private final JLabel lblMcInfo = new JLabel(
            "<html><body style='width:900px'>Shtyp butonin për të parë sa mund të ndryshojë pensioni sipas fatit të tregut.</body></html>");
    private final DefaultTableModel mcTableModel = readOnlyModel(
            "Skenari", "Rast i keq (10%)", "Mesatar (50%)", "Rast i mirë (90%)", "Mundësia për synimin");
    private final JComboBox<String> cmbInflation = new JComboBox<>(new String[]{
            "Inflacion i njejtë çdo vit",
            "Inflacion që rritet çdo vit"
    });
    private final JCheckBox chkCrisisRisk = new JCheckBox("Rrezik / Vite krize", true);

    private final JLabel lblKpiBalance = new JLabel("0.00 EUR");
    private final JLabel lblKpiPension = new JLabel("0.00 EUR/muaj");
    private final JLabel lblKpiGain = new JLabel("0.00 EUR");
    private final JLabel lblKpiBest = new JLabel("-");

    private final DefaultListModel<String> peopleListModel = new DefaultListModel<>();
    private final JList<String> peopleList = new JList<>(peopleListModel);

    private final JTextArea summaryArea = new JTextArea(10, 60);
    private final DefaultTableModel yearTableModel = readOnlyModel(
            "Viti", "Mosha", "Rroga (EUR)", "Paguar në fond", "Krizë",
            "Konservator", "Balancuar", "Dinamik", "I personalizuar");
    private final DefaultTableModel agePensionTableModel = readOnlyModel(
            "Mosha e pensionit", "Vite deri në pension",
            "Fondi (Balancuar)", "Pensioni mujor neto (nominal)", "Pensioni mujor neto (real)");
    private final DefaultTableModel reverseTableModel = readOnlyModel(
            "Parametri", "Kushtet aktuale", "Vlera e nevojshme", "Statusi / Shënim");

    private final AreaChartPanel chartPanel = new AreaChartPanel();
    private final JToggleButton tglChartMode = new JToggleButton("Shfaq: Nominal");

    private final JTextField txtTargetPension = new JTextField("800", 8);
    private final JTextField txtTargetReturn = new JTextField("5.5", 6);
    private final JTextField txtTargetRetAge = new JTextField("65", 5);
    private final JLabel lblReverseResult = new JLabel("Fondi i nevojshëm: -");

    private Scenario[] lastScenarios = new Scenario[0];
    private YearRow[] lastYearRows = new YearRow[0];
    private int lastRetirementAge = 65;

    private static DefaultTableModel readOnlyModel(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    public Pension(UserAccount loggedInUser, PersonProfile initialProfile) {
        super("Trusti — Kalkulatori i Fondit Pensional (" + loggedInUser.username + ")");
        this.loggedInUser = loggedInUser;

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1380, 890);
        setMinimumSize(new Dimension(1160, 750));
        setLocationRelativeTo(null);

        getContentPane().setBackground(BG_APP);
        setLayout(new BorderLayout(10, 10));
        ((JComponent) getContentPane()).setBorder(new EmptyBorder(10, 10, 10, 10));

        for (PersonProfile p : allProfiles) {
            if (p.owner.equals(loggedInUser.username)) people.add(p);
        }

        add(buildHeaderAndInputs(), BorderLayout.NORTH);
        add(buildPeoplePanel(), BorderLayout.WEST);
        add(buildMainTabs(), BorderLayout.CENTER);

        if (initialProfile != null) {
            addPerson(initialProfile);
        }
        if (!people.isEmpty()) {
            selectedPersonIndex = people.size() - 1;
            if (initialProfile == null) selectedPersonIndex = 0;
        }

        refreshPeopleList();
        if (selectedPersonIndex >= 0 && selectedPersonIndex < people.size()) {
            peopleList.setSelectedIndex(selectedPersonIndex);
        }
    }

    private JPanel buildHeaderAndInputs() {
        JPanel wrapper = new JPanel(new BorderLayout(8, 8));
        wrapper.setOpaque(false);

        JPanel topBar = new JPanel(new BorderLayout());
        topBar.setBackground(PRIMARY);
        topBar.setBorder(new EmptyBorder(10, 16, 10, 16));

        JLabel title = new JLabel("TRUSTI  •  Kalkulatori i Fondit Pensional");
        title.setForeground(Color.WHITE);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 17));

        JPanel rightTop = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        rightTop.setOpaque(false);
        JLabel userLbl = new JLabel("Kyçur si: " + loggedInUser.username);
        userLbl.setForeground(new Color(148, 163, 184));
        userLbl.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));

        JButton btnLogout = styleButton("Dil / Ndërro llogari", new Color(51, 65, 85), Color.WHITE);
        btnLogout.addActionListener(e -> {
            dispose();
            showStartChoiceDialog();
        });

        rightTop.add(userLbl);
        rightTop.add(btnLogout);
        topBar.add(title, BorderLayout.WEST);
        topBar.add(rightTop, BorderLayout.EAST);
        wrapper.add(topBar, BorderLayout.NORTH);

        JPanel inputCard = new JPanel(new GridLayout(3, 1, 6, 6));
        inputCard.setBackground(BG_CARD);
        inputCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER_COLOR),
                new EmptyBorder(10, 12, 10, 12)));

        txtContrib.setToolTipText("Përqindja e rrogës që shkon në fond (10% - 30%). 10% e para ndahet punëtor/punëdhënës.");
        txtCustomReturn.setToolTipText("Skenari 4: kthimi vjetor që e përcakton vetë (p.sh. 6.0)");
        txtSalaryGrowth.setToolTipText("Sa për qind rritet rroga çdo vit");

        JPanel r1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        r1.setOpaque(false);
        r1.add(new JLabel("Emri:"));
        r1.add(txtName);
        r1.add(new JLabel("Rroga bruto:"));
        r1.add(txtSalary);
        r1.add(new JLabel("Mosha:"));
        r1.add(txtAge);
        r1.add(new JLabel("Pensioni (mosha):"));
        r1.add(txtRetAge);
        r1.add(new JLabel("Gjendja:"));
        r1.add(txtSavings);
        r1.add(new JLabel("Inflacioni:"));
        r1.add(cmbInflation);
        chkCrisisRisk.setOpaque(false);
        chkCrisisRisk.addActionListener(e -> recalculateAll());
        r1.add(chkCrisisRisk);

        JPanel r2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        r2.setOpaque(false);
        r2.add(new JLabel("Kontributi %:"));
        r2.add(txtContrib);
        r2.add(new JLabel("Rritja rrogës %:"));
        r2.add(txtSalaryGrowth);
        r2.add(new JLabel("Skenari 4 %:"));
        r2.add(txtCustomReturn);

        JButton btnPension = styleButton("Llogarit pensionin", ACCENT_GREEN, Color.WHITE);
        JButton btnCalc = styleButton("Përditëso", ACCENT, Color.WHITE);
        JButton btnAdd = styleButton("Shto person", new Color(51, 65, 85), Color.WHITE);
        JButton btnUpdate = styleButton("Ndrysho", new Color(71, 85, 105), Color.WHITE);
        JButton btnDelete = styleButton("Fshi", ACCENT_RED, Color.WHITE);
        JButton btnClear = styleButton("Pastro", new Color(100, 116, 139), Color.WHITE);
        JButton btnCompare = styleButton("Krahaso", new Color(124, 58, 237), Color.WHITE);

        txtSalary.setToolTipText("Rroga mujore bruto (para tatimit), në EUR");
        txtAge.setToolTipText("Mosha juaj sot (18 - 69)");
        txtRetAge.setToolTipText("Mosha kur planifikoni të dilni në pension");
        txtSavings.setToolTipText("Sa keni tani në fondin pensional (EUR). Shkruani 0 nëse sapo filloni.");
        cmbInflation.setToolTipText("Inflacioni ul vlerën e parave me kohën. 'Në rritje' është skenar më pesimist.");
        chkCrisisRisk.setToolTipText("Nëse aktivizohet, disa vite simulohen me rënie të tregut");

        JButton btnHelp = styleButton("Ndihmë", new Color(2, 132, 199), Color.WHITE);
        btnHelp.addActionListener(e -> showHelpDialog());

        btnPension.addActionListener(e -> {
            if (recalculateAll()) showPensionPopup();
        });
        btnCalc.addActionListener(e -> recalculateAll());
        btnAdd.addActionListener(e -> addNewPersonViaPopup());
        btnUpdate.addActionListener(e -> updateSelectedPerson());
        btnDelete.addActionListener(e -> deleteSelectedPerson());
        btnClear.addActionListener(e -> clearForm());
        btnCompare.addActionListener(e -> compareAllPeople());

        for (JButton b : new JButton[]{btnPension, btnCalc, btnAdd, btnUpdate, btnDelete, btnClear, btnCompare, btnHelp}) {
            r2.add(b);
        }

        txtInflation.setToolTipText("Inflacioni vjetor i supozuar (p.sh. 3). Në skenarin 'në rritje' fillon këtu dhe rritet.");

        JPanel r3 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        r3.setOpaque(false);
        r3.add(new JLabel("Inflacioni bazë %:"));
        r3.add(txtInflation);
        JLabel autoNote = new JLabel("Komisioni i fondit (" + FUND_FEE_PERCENT
                + "% KPST) dhe tatimi mbi pensionin llogariten automatikisht.");
        autoNote.setForeground(new Color(100, 116, 139));
        r3.add(autoNote);

        inputCard.add(r1);
        inputCard.add(r2);
        inputCard.add(r3);
        wrapper.add(inputCard, BorderLayout.CENTER);

        JPanel kpiGrid = new JPanel(new GridLayout(1, 4, 10, 0));
        kpiGrid.setOpaque(false);
        kpiGrid.add(createKpiCard("Fondi më i lartë (nominal)", lblKpiBalance, ACCENT));
        kpiGrid.add(createKpiCard("Pensioni mujor neto (fuqia sot)", lblKpiPension, ACCENT_GREEN));
        kpiGrid.add(createKpiCard("Fitimi nga investimet", lblKpiGain, new Color(124, 58, 237)));
        kpiGrid.add(createKpiCard("Skenari më i mirë", lblKpiBest, new Color(217, 119, 6)));
        wrapper.add(kpiGrid, BorderLayout.SOUTH);

        return wrapper;
    }

    private void showHelpDialog() {
        String text = String.join("\n",
                "ÇFARË SHKRUAJ NË SECILËN FUSHË",
                "",
                "Rroga bruto — rroga mujore para tatimit (EUR). Nga ajo llogariten kontributet.",
                "Mosha — sa vjeç jeni sot.",
                "Pensioni (mosha) — kur planifikoni të dilni në pension. Sa më vonë, aq më shumë kontribute dhe aq më pak vite pensioni.",
                "Gjendja — sa keni tani në fond (EUR). Shkruani 0 nëse sapo filloni.",
                "Kontributi % — pjesa e rrogës që shkon në fond (10% - 30%).",
                "     • 10% e parë ndahet gjysmë-gjysmë: 5% punëtori, 5% punëdhënësi.",
                "     • Çdo gjë mbi 10% është shtesë vullnetare nga ju.",
                "Rritja rrogës % — sa rritet rroga çdo vit (p.sh. 3).",
                "Skenari 4 % — kthimi vjetor që e zgjidhni vetë për skenarin e personalizuar.",
                "Inflacioni — çmimet rriten dhe paraja vlen më pak. 'I njëjtë' = inflacioni bazë çdo vit; 'Në rritje' = fillon te inflacioni bazë dhe rritet çdo vit.",
                "Inflacioni bazë % — inflacioni vjetor i supozuar (p.sh. 3).",
                "Rrezik / Vite krize — nëse aktivizohet, disa vite simulohen me rënie të tregut.",
                "",
                "ÇFARË LLOGARITET AUTOMATIKISHT (nuk e shkruani ju)",
                "Komisioni i fondit — 0.35% në vit (KPST: 0.30% investim + 0.047% operim, raporti 2025). Zbritet nga kthimi çdo vit.",
                "Tatimi mbi pensionin — pasi llogaritet pensioni mujor, tatimohet progresivisht sipas shkallës së tatimit personal në Kosovë:",
                "     • 0% deri në 250 EUR/muaj",
                "     • 8% për pjesën nga 250 deri në 450 EUR/muaj",
                "     • 10% për pjesën mbi 450 EUR/muaj",
                "Pragjet trajtohen në euro të sotme. Pensioni që shfaqet kudo është NETO (pas tatimit).",
                "Shkalla mund të ndryshojë me ligj; ajo ruhet te TAX_THRESHOLDS / TAX_RATES në kod.",
                "",
                "SKENARËT",
                "Konservator (3.5%) — rrezik i ulët, rritje e ngadaltë.",
                "Balancuar (5.5%) — mes të dyjave.",
                "Dinamik (7.5%) — rritje më e lartë, por kriza e godet më fort.",
                "I personalizuar — kthimi që e vendosni ju.",
                "",
                "NOMINAL dhe REAL",
                "Nominal = sa para do keni në numra. Real = sa do blini me to në fuqinë e sotme (pas inflacionit).",
                "Pensioni 'real' është numri më i rëndësishëm për të kuptuar jetesën në pension.",
                "",
                "SI LLOGARITET PENSIONI",
                "Fondi ndahet në pagesa mujore deri në 80 vjeç, me kthim 3% gjatë pensionit (përafrim i tërheqjes në këste të KPST).",
                "Në KPST, nëse keni mbi 3,000 EUR në moshën e pensionit, tërheqja bëhet në këste mujore.",
                "Pensioni bazë shtetëror (~150 EUR/muaj nga mosha 65) është i veçantë nga fondi — mund ta shtoni te tab-i 'Rreziku'.",
                "",
                "RREZIKU (MONTE CARLO)",
                "Monte Carlo ekzekuton 1000 'jetë' të mundshme të tregut. 'Rast i keq' = vetëm 10% e rasteve dalin më keq; 'i mirë' = 90%.",
                "",
                "SHËNIM I RËNDËSISHËM",
                "Ky është vlerësim edukativ, jo premtim dhe jo këshillë financiare. Rezultatet e vërteta varen nga tregu,",
                "nga inflacioni dhe nga ligji në fuqi (tatimet, komisionet, rregullat e tërheqjes, vlera e pensionit bazë)."
        );
        JTextArea area = new JTextArea(text, 24, 70);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(new EmptyBorder(8, 8, 8, 8));
        area.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, new JScrollPane(area), "Ndihmë — si të përdoret", JOptionPane.INFORMATION_MESSAGE);
    }

    private JPanel createKpiCard(String label, JLabel valueLabel, Color accent) {
        JPanel card = new JPanel(new BorderLayout(2, 4));
        card.setBackground(BG_CARD);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 4, 0, 0, accent),
                new EmptyBorder(8, 12, 8, 12)));
        JLabel l = new JLabel(label);
        l.setForeground(new Color(100, 116, 139));
        l.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));

        valueLabel.setForeground(PRIMARY);
        valueLabel.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));

        card.add(l, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildPeoplePanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setPreferredSize(new Dimension(230, 0));
        panel.setBackground(BG_CARD);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER_COLOR),
                new EmptyBorder(10, 10, 10, 10)));

        JLabel hdr = new JLabel("Lista e personave");
        hdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        hdr.setForeground(PRIMARY);
        panel.add(hdr, BorderLayout.NORTH);

        peopleList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        peopleList.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        peopleList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int idx = peopleList.getSelectedIndex();
                if (idx >= 0 && idx < people.size()) {
                    selectedPersonIndex = idx;
                    loadPersonToForm(people.get(idx));
                    recalculateAll();
                }
            }
        });

        panel.add(new JScrollPane(peopleList), BorderLayout.CENTER);
        return panel;
    }

    private JTabbedPane buildMainTabs() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));

        JPanel chartWrapper = new JPanel(new BorderLayout(4, 4));
        chartWrapper.setBackground(BG_CARD);

        JPanel chartBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        chartBar.setBackground(BG_CARD);
        tglChartMode.setFocusPainted(false);
        tglChartMode.addActionListener(e -> {
            boolean showReal = tglChartMode.isSelected();
            tglChartMode.setText(showReal ? "Shfaq: Real (fuqia sot)" : "Shfaq: Nominal");
            chartPanel.setShowReal(showReal);
        });
        chartBar.add(new JLabel("Pamja e grafikut:"));
        chartBar.add(tglChartMode);

        chartWrapper.add(chartBar, BorderLayout.NORTH);
        chartWrapper.add(chartPanel, BorderLayout.CENTER);

        summaryArea.setEditable(false);
        summaryArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        summaryArea.setBackground(new Color(248, 250, 252));
        summaryArea.setBorder(new EmptyBorder(10, 10, 10, 10));

        JSplitPane overviewSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, chartWrapper, new JScrollPane(summaryArea));
        overviewSplit.setDividerLocation(420);
        overviewSplit.setResizeWeight(0.68);
        tabs.addTab("Grafiku & Përmbledhja", overviewSplit);

        JTable yearTable = new JTable(yearTableModel);
        styleTable(yearTable, true);
        tabs.addTab("Tabela vit për vit", new JScrollPane(yearTable));

        JTable ageTable = new JTable(agePensionTableModel);
        styleTable(ageTable, false);
        tabs.addTab("Pensioni 60 - 70 vjeç", new JScrollPane(ageTable));

        JPanel reversePanel = new JPanel(new BorderLayout(12, 12));
        reversePanel.setBackground(BG_CARD);
        reversePanel.setBorder(new EmptyBorder(16, 16, 16, 16));

        JPanel revTop = new JPanel(new BorderLayout(8, 8));
        revTop.setOpaque(false);

        JPanel revInputs = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        revInputs.setOpaque(false);
        revInputs.add(new JLabel("Pensioni i dëshiruar mujor NETO (EUR):"));
        revInputs.add(txtTargetPension);
        revInputs.add(new JLabel("Kthimi vjetor %:"));
        revInputs.add(txtTargetReturn);
        revInputs.add(new JLabel("Mosha e pensionit:"));
        revInputs.add(txtTargetRetAge);

        JButton btnReverse = styleButton("Llogarit tabelën", ACCENT, Color.WHITE);
        btnReverse.addActionListener(e -> calculateReverseContribution());
        revInputs.add(btnReverse);

        lblReverseResult.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        lblReverseResult.setForeground(PRIMARY);
        lblReverseResult.setBorder(new EmptyBorder(6, 10, 6, 10));

        JPanel targetBanner = new JPanel(new BorderLayout());
        targetBanner.setBackground(new Color(239, 246, 255));
        targetBanner.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 4, 0, 0, ACCENT),
                new EmptyBorder(6, 10, 6, 10)));
        targetBanner.add(lblReverseResult, BorderLayout.WEST);

        revTop.add(revInputs, BorderLayout.NORTH);
        revTop.add(targetBanner, BorderLayout.SOUTH);

        JTable reverseTable = new JTable(reverseTableModel);
        styleTable(reverseTable, false);
        reverseTable.setRowHeight(34);

        reversePanel.add(revTop, BorderLayout.NORTH);
        reversePanel.add(new JScrollPane(reverseTable), BorderLayout.CENTER);
        tabs.addTab("Llogaritje e kundërt", reversePanel);

        JPanel mcPanel = new JPanel(new BorderLayout(10, 10));
        mcPanel.setBackground(BG_CARD);
        mcPanel.setBorder(new EmptyBorder(16, 16, 16, 16));

        JPanel mcTop = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        mcTop.setOpaque(false);
        JButton btnMc = styleButton("Ndiq " + MONTE_CARLO_RUNS + " simulime", ACCENT, Color.WHITE);
        btnMc.addActionListener(e -> runMonteCarlo());
        chkBasicPension.setOpaque(false);
        mcTop.add(btnMc);
        mcTop.add(chkBasicPension);

        lblMcInfo.setBorder(new EmptyBorder(4, 10, 4, 10));
        JPanel mcNorth = new JPanel(new BorderLayout(4, 4));
        mcNorth.setOpaque(false);
        mcNorth.add(mcTop, BorderLayout.NORTH);
        mcNorth.add(lblMcInfo, BorderLayout.SOUTH);

        JTable mcTable = new JTable(mcTableModel);
        styleTable(mcTable, false);
        mcTable.setRowHeight(34);
        mcPanel.add(mcNorth, BorderLayout.NORTH);
        mcPanel.add(new JScrollPane(mcTable), BorderLayout.CENTER);
        tabs.addTab("Rreziku (Monte Carlo)", mcPanel);

        tabs.setSelectedIndex(0);

        return tabs;
    }

    private void styleTable(JTable table, boolean highlightRetirement) {
        table.setRowHeight(26);
        table.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        table.setGridColor(new Color(226, 232, 240));
        table.setShowVerticalLines(false);
        table.getTableHeader().setBackground(PRIMARY);
        table.getTableHeader().setForeground(Color.WHITE);
        table.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        table.getTableHeader().setPreferredSize(new Dimension(0, 32));

        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tbl, Object val, boolean isSelected,
                                                           boolean hasFocus, int row, int col) {
                Component c = super.getTableCellRendererComponent(tbl, val, isSelected, hasFocus, row, col);
                if (!isSelected) {
                    c.setBackground(row % 2 == 0 ? Color.WHITE : new Color(241, 245, 249));
                    c.setForeground(PRIMARY);
                    if (highlightRetirement && col == 4 && "PO".equals(val)) {
                        c.setBackground(new Color(254, 226, 226));
                        c.setForeground(ACCENT_RED);
                    }
                    if (highlightRetirement && col == 1 && val != null) {
                        try {
                            if (Integer.parseInt(val.toString()) == lastRetirementAge) {
                                c.setBackground(new Color(209, 250, 229));
                                c.setFont(getFont().deriveFont(Font.BOLD));
                            }
                        } catch (NumberFormatException ignored) {

                        }
                    }
                }
                setHorizontalAlignment(col <= 1 || (highlightRetirement && col == 4)
                        ? SwingConstants.CENTER : SwingConstants.RIGHT);
                return c;
            }
        };

        for (int i = 0; i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setCellRenderer(renderer);
        }
    }

    private static JButton styleButton(String text, Color bg, Color fg) {
        JButton b = new JButton(text);
        b.setBackground(bg);
        b.setForeground(fg);
        b.setFocusPainted(false);
        b.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        b.setBorder(new EmptyBorder(7, 11, 7, 11));
        return b;
    }

    private void addPerson(PersonProfile p) {
        allProfiles.add(p);
        people.add(p);
        saveProfilesToFile();
    }

    private void addNewPersonViaPopup() {
        PersonProfile np = promptProfilePopup(loggedInUser, "");
        if (np == null) return;
        addPerson(np);
        refreshPeopleList();
        selectedPersonIndex = people.size() - 1;
        peopleList.setSelectedIndex(selectedPersonIndex);
    }

    private void refreshPeopleList() {
        peopleListModel.clear();
        for (int i = 0; i < people.size(); i++) {
            PersonProfile p = people.get(i);
            peopleListModel.addElement((i + 1) + ". " + p.name + " (" + p.currentAge + " vjeç)");
        }
    }

    private void clearForm() {
        for (JTextField f : new JTextField[]{txtName, txtSalary, txtAge, txtRetAge,
                txtSavings, txtContrib, txtSalaryGrowth, txtCustomReturn}) {
            f.setText("");
        }
        cmbInflation.setSelectedIndex(0);
        txtInflation.setText(String.valueOf(DEFAULT_INFLATION));
        peopleList.clearSelection();
        selectedPersonIndex = -1;
    }

    private void deleteSelectedPerson() {
        if (selectedPersonIndex < 0 || selectedPersonIndex >= people.size()) {
            JOptionPane.showMessageDialog(this, "Zgjidhni një person nga lista për ta fshirë.",
                    "Kujdes", JOptionPane.WARNING_MESSAGE);
            return;
        }
        PersonProfile victim = people.get(selectedPersonIndex);
        int ok = JOptionPane.showConfirmDialog(this, "Të fshihet \"" + victim.name + "\"?",
                "Konfirmo", JOptionPane.YES_NO_OPTION);
        if (ok != JOptionPane.YES_OPTION) return;

        people.remove(victim);
        allProfiles.remove(victim);
        saveProfilesToFile();
        refreshPeopleList();

        if (!people.isEmpty()) {
            selectedPersonIndex = 0;
            peopleList.setSelectedIndex(0);
        } else {
            clearForm();
            lastYearRows = new YearRow[0];
            lastScenarios = new Scenario[0];
            yearTableModel.setRowCount(0);
            agePensionTableModel.setRowCount(0);
            reverseTableModel.setRowCount(0);
            summaryArea.setText("");
            chartPanel.setData(lastYearRows, lastScenarios);
        }
    }

    private void updateSelectedPerson() {
        PersonProfile p = readFormToPerson(true);
        if (p == null) return;
        if (selectedPersonIndex < 0 || selectedPersonIndex >= people.size()) {
            addPerson(p);
            selectedPersonIndex = people.size() - 1;
        } else {
            PersonProfile old = people.get(selectedPersonIndex);
            people.set(selectedPersonIndex, p);
            allProfiles.set(allProfiles.indexOf(old), p);
            saveProfilesToFile();
        }
        refreshPeopleList();
        peopleList.setSelectedIndex(selectedPersonIndex);
        recalculateAll();
    }

    private PersonProfile readFormToPerson(boolean showErrorDialog) {
        String name = txtName.getText().trim();
        if (name.isEmpty()) name = loggedInUser.username;
        try {
            return parseProfile(loggedInUser.username, name, txtSalary.getText(), txtAge.getText(),
                    txtRetAge.getText(), txtSavings.getText(), txtContrib.getText(),
                    txtSalaryGrowth.getText(), txtCustomReturn.getText(),
                    cmbInflation.getSelectedIndex() == 0, txtInflation.getText());
        } catch (IllegalArgumentException ex) {
            if (showErrorDialog) {
                JOptionPane.showMessageDialog(this, ex.getMessage(), "Të dhëna të pavlefshme", JOptionPane.WARNING_MESSAGE);
            }
            return null;
        }
    }

    private void loadPersonToForm(PersonProfile p) {
        txtName.setText(p.name);
        txtSalary.setText(String.valueOf(p.salary));
        txtAge.setText(String.valueOf(p.currentAge));
        txtRetAge.setText(String.valueOf(p.retirementAge));
        txtSavings.setText(String.valueOf(p.startSavings));
        txtContrib.setText(String.valueOf(p.contributionPercent));
        txtSalaryGrowth.setText(String.valueOf(p.salaryGrowth));
        txtCustomReturn.setText(String.valueOf(p.customReturnPercent));
        cmbInflation.setSelectedIndex(p.constantInflation ? 0 : 1);
        txtInflation.setText(String.valueOf(p.inflationPercent));
    }

    static PersonProfile parseProfile(String owner, String name, String salaryS, String ageS, String retAgeS,
                                      String savingsS, String contribS, String growthS, String customRetS,
                                      boolean constantInf, String inflS) {
        double salary = parseStrictDouble(salaryS, 100, 100_000, "Rroga bruto");
        int age = parseStrictInt(ageS, 18, 69, "Mosha aktuale");
        int retAge = parseStrictInt(retAgeS, age + 1, 75, "Mosha e pensionit");
        double savings = parseStrictDouble(savingsS, 0, 10_000_000, "Gjendja aktuale");
        double contrib = parseStrictDouble(contribS, MIN_CONTRIBUTION, MAX_CONTRIBUTION, "Kontributi %");
        double growth = parseStrictDouble(growthS, 0, 25, "Rritja e rrogës %");
        double customRet = parseStrictDouble(customRetS, 0, 30, "Skenari 4 %");
        double infl = optDouble(inflS, DEFAULT_INFLATION, 0, MAX_INFLATION, "Inflacioni bazë %");
        return new PersonProfile(owner, name, salary, age, retAge, savings, contrib, growth, customRet, constantInf, infl);
    }

    private static double[] splitMonthlyContribution(double salary, double totalPercent) {
        double basePercent = Math.min(totalPercent, MIN_CONTRIBUTION);
        double halfBase = (salary * (basePercent / 100.0)) / 2.0;
        double extraPercent = Math.max(totalPercent - MIN_CONTRIBUTION, 0.0);
        double voluntary = salary * (extraPercent / 100.0);
        return new double[]{halfBase, halfBase, voluntary, (halfBase * 2) + voluntary};
    }

    private boolean recalculateAll() {
        PersonProfile p = readFormToPerson(true);
        if (p == null) return false;

        lastRetirementAge = p.retirementAge;
        int years = Math.max(1, p.retirementAge - p.currentAge);
        boolean crisis = chkCrisisRisk.isSelected();

        double[] inflationPath = buildInflationPath(years, p.constantInflation, p.seed(), p.inflationPercent);
        double avgInflation = (Math.pow(cumulativeFactor(inflationPath), 1.0 / years) - 1.0) * 100.0;

        Scenario[] scenarios = makeScenarios(p);
        lastScenarios = scenarios;
        lastYearRows = simulate(p, p.retirementAge, inflationPath, scenarios, crisis);

        Scenario best = scenarios[0];
        Scenario maxBal = scenarios[0];
        for (Scenario s : scenarios) {
            if (s.realMonthlyPension > best.realMonthlyPension) best = s;
            if (s.finalBalance > maxBal.finalBalance) maxBal = s;
        }
        lblKpiBalance.setText(String.format("%,.2f EUR", maxBal.finalBalance));
        lblKpiPension.setText(String.format("%,.2f EUR/muaj", best.realMonthlyPension));
        lblKpiGain.setText(String.format("%,.2f EUR", maxBal.interestEarned));
        lblKpiBest.setText(best.name);

        double[] split = splitMonthlyContribution(p.salary, p.contributionPercent);
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Profili: %s | Mosha: %d -> %d (%d vite) | Inflacioni: %s (mes. %.2f%%) | Rreziku: %s%n",
                p.name, p.currentAge, p.retirementAge, years,
                p.constantInflation ? "Konstant" : "Në rritje", avgInflation,
                crisis ? "AKTIV" : "JO AKTIV"));
        sb.append(String.format("Kontributi mujor: %,.2f EUR  [Punëtori: %,.2f | Punëdhënësi: %,.2f | Vullnetare: %,.2f]%n",
                split[3], split[0], split[1], split[2]));
        sb.append(String.format("%-18s %-9s %-7s %-16s %-16s %-16s %-12s %-16s%n",
                "Skenari", "Kthimi %", "Kriza", "Fondi nominal", "Fondi real", "Pension bruto*", "Tatimi*", "Pension neto*"));
        sb.append("-".repeat(120)).append("\n");
        for (Scenario s : scenarios) {
            sb.append(String.format("%-18s %-9.2f %-7d %-16.2f %-16.2f %-16.2f %-12.2f %-16.2f%n",
                    s.name, s.annualReturn, s.crisisCount, s.finalBalance, s.realValue,
                    s.realGrossPension, s.realMonthlyTax, s.realMonthlyPension));
        }
        sb.append(String.format("%n* EUR/muaj në fuqinë e sotme. Tatimi mbi pensionin llogaritet automatikisht: "
                + "0%% deri %.0f EUR, %.0f%% deri %.0f EUR, %.0f%% mbi %.0f EUR (shkalla progresive).%n",
                TAX_THRESHOLDS[0], TAX_RATES[1], TAX_THRESHOLDS[1], TAX_RATES[2], TAX_THRESHOLDS[1]));
        sb.append(String.format("Komisioni i fondit: %.2f%% në vit (zbritur nga kthimi).%n", FUND_FEE_PERCENT));
        summaryArea.setText(sb.toString());
        summaryArea.setCaretPosition(0);

        yearTableModel.setRowCount(0);
        for (YearRow r : lastYearRows) {
            yearTableModel.addRow(new Object[]{
                    r.year, r.age,
                    String.format("%,.2f", r.salary),
                    String.format("%,.2f", r.paidThisYear),
                    r.crisisYear ? "PO" : "-",
                    String.format("%,.2f", r.balances[0]),
                    String.format("%,.2f", r.balances[1]),
                    String.format("%,.2f", r.balances[2]),
                    String.format("%,.2f", r.balances[3])
            });
        }

        chartPanel.setData(lastYearRows, scenarios);
        fillAgePensionTable(p, crisis);
        return true;
    }

    private void fillAgePensionTable(PersonProfile p, boolean crisis) {
        agePensionTableModel.setRowCount(0);
        for (int retAge = 60; retAge <= 70; retAge += 2) {
            if (retAge <= p.currentAge) continue;
            int yrs = retAge - p.currentAge;
            double[] inf = buildInflationPath(yrs, p.constantInflation, p.seed(), p.inflationPercent);
            Scenario[] sc = makeScenarios(p);
            simulate(p, retAge, inf, sc, crisis);
            Scenario bal = sc[BALANCED_INDEX];
            agePensionTableModel.addRow(new Object[]{
                    retAge, yrs,
                    String.format("%,.2f EUR", bal.finalBalance),
                    String.format("%,.2f EUR", bal.monthlyPension),
                    String.format("%,.2f EUR", bal.realMonthlyPension)
            });
        }
    }

    private static double percentile(double[] sorted, double q) {
        int idx = (int) Math.min(sorted.length - 1, Math.floor(q * sorted.length));
        return sorted[idx];
    }

    private static double[][] monteCarlo(PersonProfile p, boolean crisis, int runs) {
        int years = Math.max(1, p.retirementAge - p.currentAge);
        int nSc = makeScenarios(p).length;
        double[][] out = new double[nSc][runs];
        for (int k = 0; k < runs; k++) {
            long seed = p.seed() * 1_000_003L + k;
            double[] inf = buildInflationPath(years, p.constantInflation, seed, p.inflationPercent);
            Scenario[] sc = makeScenarios(p);
            simulate(p, p.retirementAge, inf, sc, crisis, seed);
            for (int i = 0; i < nSc; i++) out[i][k] = sc[i].realMonthlyPension;
        }
        for (double[] arr : out) Arrays.sort(arr);
        return out;
    }

    private void runMonteCarlo() {
        PersonProfile p = readFormToPerson(true);
        if (p == null) return;
        double target;
        try {
            target = parseStrictDouble(txtTargetPension.getText(), 1, 100_000,
                    "Pensioni i dëshiruar (te tab-i Llogaritje e kundërt)");
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Gabim", JOptionPane.WARNING_MESSAGE);
            return;
        }
        boolean crisis = chkCrisisRisk.isSelected();
        double extra = chkBasicPension.isSelected() ? BASIC_STATE_PENSION : 0.0;
        double[][] res = monteCarlo(p, crisis, MONTE_CARLO_RUNS);
        Scenario[] names = makeScenarios(p);

        mcTableModel.setRowCount(0);
        for (int i = 0; i < res.length; i++) {
            double[] a = res[i];
            int ok = 0;
            for (double v : a) if (v + extra >= target) ok++;
            mcTableModel.addRow(new Object[]{
                    names[i].name,
                    String.format("%,.2f EUR", percentile(a, 0.10) + extra),
                    String.format("%,.2f EUR", percentile(a, 0.50) + extra),
                    String.format("%,.2f EUR", percentile(a, 0.90) + extra),
                    String.format("%.0f%%", 100.0 * ok / a.length)
            });
        }
        String warn = (!crisis && p.constantInflation)
                ? " <b>Kujdes:</b> pa rrezik krize dhe me inflacion konstant nuk ka rastësi, prandaj të gjitha rastet dalin të njëjta."
                : "";
        lblMcInfo.setText(String.format(
                "<html><body style='width:900px'>Pensioni mujor <b>neto, në fuqinë e sotme</b> (pas komisionit, inflacionit dhe tatimit), nga %d simulime. "
                        + "Synimi: %,.0f EUR/muaj (nga tab-i \"Llogaritje e kundërt\"). "
                        + "\"Rast i keq\" = vetëm 10%% e rasteve dalin më keq.%s</body></html>",
                MONTE_CARLO_RUNS, target, warn));
    }

    private void compareAllPeople() {
        if (people.isEmpty()) return;
        StringBuilder sb = new StringBuilder("=== KRAHASIMI I PERSONAVE (Skenari Balancuar) ===\n\n");
        sb.append(String.format("%-18s %-8s %-14s %-18s %-22s%n",
                "Emri", "Mosha", "Rroga", "Fondi (nominal)", "Pensioni mujor neto"));
        sb.append("-".repeat(86)).append("\n");

        for (PersonProfile p : people) {
            int years = Math.max(1, p.retirementAge - p.currentAge);
            double[] inf = buildInflationPath(years, p.constantInflation, p.seed(), p.inflationPercent);
            Scenario[] sc = makeScenarios(p);
            simulate(p, p.retirementAge, inf, sc, chkCrisisRisk.isSelected());
            Scenario bal = sc[BALANCED_INDEX];
            sb.append(String.format("%-18s %-8d %-14.2f %-18.2f %-22.2f%n",
                    p.name, p.currentAge, p.salary, bal.finalBalance, bal.monthlyPension));
        }
        JTextArea area = new JTextArea(sb.toString(), 14, 70);
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JOptionPane.showMessageDialog(this, new JScrollPane(area),
                "Krahasimi i personave", JOptionPane.INFORMATION_MESSAGE);
    }

    private void showPensionPopup() {
        PersonProfile p = readFormToPerson(false);
        if (p == null || lastScenarios.length == 0) return;

        double[] split = splitMonthlyContribution(p.salary, p.contributionPercent);
        double basePct = Math.min(p.contributionPercent, MIN_CONTRIBUTION) / 2.0;
        Scenario best = lastScenarios[0];
        for (Scenario s : lastScenarios) {
            if (s.realMonthlyPension > best.realMonthlyPension) best = s;
        }

        StringBuilder msg = new StringBuilder();
        msg.append("Përmbledhja e pensionit — ").append(p.name)
                .append(" (mosha ").append(lastRetirementAge).append(" vjeç)\n");
        msg.append("Modaliteti i rrezikut: ").append(chkCrisisRisk.isSelected() ? "AKTIV (me vite krize)" : "JO AKTIV").append("\n\n");
        msg.append(String.format("Kontributi fillestar mujor: %,.2f EUR (%.1f%%)%n", split[3], p.contributionPercent));
        msg.append(String.format("  • Punëtori (%.1f%%): %,.2f EUR/muaj%n", basePct, split[0]));
        msg.append(String.format("  • Punëdhënësi (%.1f%%): %,.2f EUR/muaj%n", basePct, split[1]));
        if (split[2] > 0) {
            msg.append(String.format("  • Shtesë vullnetare: %,.2f EUR/muaj%n", split[2]));
        }
        msg.append("\nSkenarët (pensioni është NETO pas tatimit):\n");
        for (Scenario s : lastScenarios) {
            msg.append(String.format("• %-16s | Fondi: %,.2f EUR | Pensioni: %,.2f EUR (real: %,.2f EUR) | Tatimi: %,.2f EUR/muaj | Kriza: %d%n",
                    s.name, s.finalBalance, s.monthlyPension, s.realMonthlyPension, s.monthlyTax, s.crisisCount));
        }
        msg.append("\nSkenari më i favorshëm: ").append(best.name);
        JOptionPane.showMessageDialog(this, msg.toString(), "Llogaritja e pensionit", JOptionPane.INFORMATION_MESSAGE);
    }

    private YearRow[] simulate(PersonProfile p, int retirementAge, double[] inflationPath,
                               Scenario[] scenarios, boolean includeCrisis) {
        return simulate(p, retirementAge, inflationPath, scenarios, includeCrisis, p.seed());
    }

    private static YearRow[] simulate(PersonProfile p, int retirementAge, double[] inflationPath,
                                      Scenario[] scenarios, boolean includeCrisis, long seed) {
        int years = Math.max(1, retirementAge - p.currentAge);
        int n = scenarios.length;

        double[] balances = new double[n];
        double[] totalPaid = new double[n];
        double[] salaries = new double[n];
        double[] growth = new double[n];

        Random rnd = new Random(seed);

        for (int i = 0; i < n; i++) {
            balances[i] = p.startSavings;
            totalPaid[i] = p.startSavings;
            salaries[i] = p.salary;
            growth[i] = 1.0;
            scenarios[i].crisisCount = 0;
        }

        YearRow[] rows = new YearRow[years];
        double cumulative = 1.0;

        for (int y = 0; y < years; y++) {
            cumulative *= (1.0 + inflationPath[y] / 100.0);
            boolean crisisThisYear = includeCrisis && (y >= CRISIS_FREE_YEARS) && (rnd.nextDouble() < CRISIS_PROBABILITY);
            double paidYear0 = 0;
            double salaryThisYear = salaries[0];

            for (int i = 0; i < n; i++) {
                Scenario s = scenarios[i];
                double shock = (rnd.nextDouble() * 2.0 - 1.0) * (s.volatilityPercent / 100.0);
                double netReturn = (s.annualReturn - FUND_FEE_PERCENT) / 100.0;
                double effectiveReturn = includeCrisis
                        ? Math.max(MIN_RETURN_FLOOR, netReturn + shock)
                        : netReturn;
                double monthlyRate = Math.pow(1.0 + effectiveReturn, 1.0 / 12.0) - 1.0;
                growth[i] *= (1.0 + effectiveReturn);

                for (int m = 1; m <= 12; m++) {
                    double monthlyContrib = salaries[i] * (s.contributionPercent / 100.0);
                    balances[i] = balances[i] * (1.0 + monthlyRate) + monthlyContrib;
                    totalPaid[i] += monthlyContrib;
                    if (i == 0) paidYear0 += monthlyContrib;
                }

                if (crisisThisYear) {
                    balances[i] *= (1.0 - s.crisisDropPercent / 100.0);
                    growth[i] *= (1.0 - s.crisisDropPercent / 100.0);
                    s.crisisCount++;
                }
            }

            YearRow yr = new YearRow(y + 1, p.currentAge + y + 1, salaryThisYear, paidYear0, crisisThisYear, n);
            for (int i = 0; i < n; i++) {
                yr.balances[i] = balances[i];
                yr.realBalances[i] = balances[i] / cumulative;
            }
            rows[y] = yr;

            for (int i = 0; i < n; i++) {
                salaries[i] *= (1.0 + scenarios[i].salaryGrowth / 100.0);
            }
        }

        double totalCumulative = cumulativeFactor(inflationPath);
        double avgInflation = Math.pow(totalCumulative, 1.0 / years) - 1.0;
        int payoutMonths = Math.max(1, (LIFE_EXPECTANCY - retirementAge) * 12);
        double rPay = Math.pow(1.0 + RETIREMENT_RETURN / 100.0, 1.0 / 12.0) - 1.0;

        for (int i = 0; i < n; i++) {
            Scenario s = scenarios[i];
            s.finalBalance = balances[i];
            s.growthFactor = growth[i];
            s.totalInvested = totalPaid[i];
            s.interestEarned = balances[i] - totalPaid[i];
            s.realValue = balances[i] / totalCumulative;
            s.realReturn = ((1.0 + s.annualReturn / 100.0) / (1.0 + avgInflation) - 1.0) * 100.0;

            double gross = (rPay == 0)
                    ? balances[i] / payoutMonths
                    : balances[i] * rPay / (1.0 - Math.pow(1.0 + rPay, -payoutMonths));

            double realGross = gross / totalCumulative;
            double realTax = monthlyPensionTax(realGross);
            double effectiveRate = realGross > 0 ? realTax / realGross : 0.0;

            s.grossMonthlyPension = gross;
            s.monthlyTax = gross * effectiveRate;
            s.monthlyPension = gross - s.monthlyTax;
            s.realGrossPension = realGross;
            s.realMonthlyTax = realTax;
            s.realMonthlyPension = realGross - realTax;
        }
        return rows;
    }

    private void calculateReverseContribution() {
        PersonProfile p = readFormToPerson(true);
        if (p == null) return;

        try {
            double targetPension = parseStrictDouble(txtTargetPension.getText(), 1, 100_000, "Pensioni i dëshiruar");
            double grossReturn = parseStrictDouble(txtTargetReturn.getText(), 0, 30, "Kthimi vjetor %");
            double annualReturn = Math.max(0.0, grossReturn - FUND_FEE_PERCENT);
            int retAge = parseStrictInt(txtTargetRetAge.getText(), p.currentAge + 1, 75, "Mosha e pensionit");
            int years = Math.max(1, retAge - p.currentAge);

            int payoutMonths = Math.max(1, (LIFE_EXPECTANCY - retAge) * 12);
            double rPay = Math.pow(1.0 + RETIREMENT_RETURN / 100.0, 1.0 / 12.0) - 1.0;
            double grossTarget = grossFromNet(targetPension);
            double requiredBalance = (rPay == 0)
                    ? grossTarget * payoutMonths
                    : grossTarget * (1.0 - Math.pow(1.0 + rPay, -payoutMonths)) / rPay;

            double neededPct = solve(x -> simulateFinalBalance(p.startSavings, p.salary, x,
                    p.salaryGrowth, annualReturn, years), requiredBalance, 0.0, 100.0);
            double neededFirstMonth = p.salary * (neededPct / 100.0);
            String contribStatus = (neededPct < MIN_CONTRIBUTION)
                    ? "Nën minimumin 10%"
                    : (neededPct > MAX_CONTRIBUTION ? "Mbi maksimumin 30%" : "Brenda kufirit 10–30%");

            double neededSalary = solve(x -> simulateFinalBalance(p.startSavings, x, p.contributionPercent,
                    p.salaryGrowth, annualReturn, years), requiredBalance, 0.0, 50_000.0);
            String salaryStatus = neededSalary <= p.salary ? "Më e ulët se rroga aktuale" : "Më e lartë se rroga aktuale";

            double neededGrowth = solve(x -> simulateFinalBalance(p.startSavings, p.salary, p.contributionPercent,
                    x, annualReturn, years), requiredBalance, 0.0, 30.0);
            String growthStatus = neededGrowth <= p.salaryGrowth ? "Lehtësisht e arritshme" : "Kërkon rritje më të shpejtë";

            double neededReturn = solve(x -> simulateFinalBalance(p.startSavings, p.salary, p.contributionPercent,
                    p.salaryGrowth, x, years), requiredBalance, 0.0, 30.0);
            String returnStatus = neededReturn <= annualReturn ? "Brenda kthimit të zgjedhur" : "Kërkon kthim më të lartë";

            lblReverseResult.setText(String.format(
                    "Fondi i nevojshëm në %d vjeç (për %,.0f EUR/muaj neto, %,.0f bruto): %,.2f EUR",
                    retAge, targetPension, grossTarget, requiredBalance));

            reverseTableModel.setRowCount(0);
            reverseTableModel.addRow(new Object[]{
                    "Kontributi mujor fillestar",
                    String.format("%.1f%% (%,.2f EUR)", p.contributionPercent, p.salary * p.contributionPercent / 100.0),
                    String.format("~%,.2f EUR/muaj (%.1f%%)", neededFirstMonth, neededPct),
                    contribStatus});
            reverseTableModel.addRow(new Object[]{
                    "Rroga bruto fillestare",
                    String.format("%,.2f EUR", p.salary),
                    String.format("~%,.2f EUR", neededSalary),
                    salaryStatus});
            reverseTableModel.addRow(new Object[]{
                    "Rritja vjetore e rrogës",
                    String.format("%.1f%% / vit", p.salaryGrowth),
                    String.format("~%.2f%% / vit", neededGrowth),
                    growthStatus});
            reverseTableModel.addRow(new Object[]{
                    "Kthimi vjetor i investimit",
                    String.format("%.1f%% / vit (neto: %.1f%%)", grossReturn, annualReturn),
                    String.format("~%.2f%% / vit", neededReturn + FUND_FEE_PERCENT),
                    returnStatus});
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Gabim", JOptionPane.WARNING_MESSAGE);
        }
    }

    static double solve(DoubleUnaryOperator balanceFn, double target, double lo, double hi) {
        for (int i = 0; i < 80; i++) {
            double mid = (lo + hi) / 2.0;
            if (balanceFn.applyAsDouble(mid) < target) lo = mid;
            else hi = mid;
        }
        return (lo + hi) / 2.0;
    }

    private static double simulateFinalBalance(double startSavings, double startSalary,
                                               double contribPct, double salaryGrowthPct,
                                               double annualReturnPct, int years) {
        double rInv = Math.pow(1.0 + annualReturnPct / 100.0, 1.0 / 12.0) - 1.0;
        double bal = startSavings;
        double sal = startSalary;
        for (int y = 0; y < years; y++) {
            for (int m = 0; m < 12; m++) {
                bal = bal * (1.0 + rInv) + sal * (contribPct / 100.0);
            }
            sal *= (1.0 + salaryGrowthPct / 100.0);
        }
        return bal;
    }

    private static double[] buildInflationPath(int years, boolean constant, long seed, double base) {
        double[] path = new double[years];
        if (constant) {
            Arrays.fill(path, base);
            return path;
        }
        Random rnd = new Random(seed + 1);
        path[0] = base;
        for (int i = 1; i < years; i++) {
            double inc = MIN_YEARLY_INCREASE + rnd.nextDouble() * (MAX_YEARLY_INCREASE - MIN_YEARLY_INCREASE);
            path[i] = Math.min(MAX_INFLATION, path[i - 1] + inc);
        }
        return path;
    }

    private static double cumulativeFactor(double[] path) {
        double factor = 1.0;
        for (double rate : path) factor *= 1.0 + rate / 100.0;
        return factor;
    }

    private static double optDouble(String s, double def, double min, double max, String fieldName) {
        if (s == null || s.trim().isEmpty()) return def;
        return parseStrictDouble(s, min, max, fieldName);
    }

    private static double parseStrictDouble(String s, double min, double max, String fieldName) {
        String clean = s.trim().replace(",", ".");
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("Plotësoni fushën: " + fieldName);
        }
        double v;
        try {
            v = Double.parseDouble(clean);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(fieldName + " duhet të jetë numër i vlefshëm.");
        }
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            throw new IllegalArgumentException(fieldName + " duhet të jetë numër i vlefshëm.");
        }

        if (v < min || v > max) {
            throw new IllegalArgumentException(
                    String.format("%s duhet të jetë mes %.1f dhe %.1f.", fieldName, min, max));
        }
        return v;
    }

    private static int parseStrictInt(String s, int min, int max, String fieldName) {
        String clean = s.trim();
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("Plotësoni fushën: " + fieldName);
        }
        int v;
        try {
            v = Integer.parseInt(clean);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(fieldName + " duhet të jetë numër i plotë i vlefshëm.");
        }
        if (v < min || v > max) {
            throw new IllegalArgumentException(
                    String.format("%s duhet të jetë mes %d dhe %d.", fieldName, min, max));
        }
        return v;
    }

    private static String newSalt() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    private static String hashPassword(String password, String saltB64) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(),
                    Base64.getDecoder().decode(saltB64), PBKDF2_ITERATIONS, 256);
            byte[] out = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Hash-imi i fjalëkalimit dështoi", e);
        }
    }

    private static void reportIoError(String what, Exception e) {
        System.err.println(what + ": " + e);
        JOptionPane.showMessageDialog(null, what + "\n" + e.getMessage(), "Gabim skedari", JOptionPane.ERROR_MESSAGE);
    }

    private static void loadAccountsFromFile() {
        accounts.clear();
        Path p = Path.of(USERS_FILE);
        if (!Files.exists(p)) return;
        boolean migrated = false;
        try {
            for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                String[] parts = line.split("\\|", -1);
                if (parts.length == 4) {
                    accounts.add(new UserAccount(parts[0], parts[1], parts[2], parts[3]));
                } else if (parts.length == 3) {
                    accounts.add(UserAccount.create(parts[0], parts[1], parts[2]));
                    migrated = true;
                }
            }
        } catch (IOException e) {
            reportIoError("Nuk u lexua " + USERS_FILE, e);
        }
        if (migrated) saveAccountsToFile();
    }

    private static void saveAccountsToFile() {
        try (PrintWriter out = new PrintWriter(new OutputStreamWriter(new FileOutputStream(USERS_FILE), StandardCharsets.UTF_8))) {
            for (UserAccount acc : accounts) {
                out.println(acc.username.replace("|", "/") + "|"
                        + acc.contact.replace("|", "/") + "|"
                        + acc.salt + "|" + acc.hash);
            }
        } catch (IOException e) {
            reportIoError("Nuk u ruajt " + USERS_FILE, e);
        }
    }

    private static void loadProfilesFromFile() {
        allProfiles.clear();
        Path p = Path.of(PROFILES_FILE);
        if (!Files.exists(p)) return;
        List<String> lines;
        try {
            lines = Files.readAllLines(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            reportIoError("Nuk u lexua " + PROFILES_FILE, e);
            return;
        }
        int bad = 0;
        for (String line : lines) {
            if (line.isBlank()) continue;
            try {
                String[] c = line.split(",", -1);
                if (c.length != 9 && c.length != 10 && c.length != 11 && c.length != 13) {
                    throw new IllegalArgumentException("kolona të gabuara");
                }
                int o = c.length >= 10 ? 1 : 0;
                String owner = c.length >= 10 ? c[0] : "";
                double infl = DEFAULT_INFLATION;
                if (c.length == 11) infl = Double.parseDouble(c[10]);
                else if (c.length == 13) infl = Double.parseDouble(c[11]);
                allProfiles.add(new PersonProfile(owner, c[o],
                        Double.parseDouble(c[o + 1]), Integer.parseInt(c[o + 2]), Integer.parseInt(c[o + 3]),
                        Double.parseDouble(c[o + 4]), Double.parseDouble(c[o + 5]), Double.parseDouble(c[o + 6]),
                        Double.parseDouble(c[o + 7]), Boolean.parseBoolean(c[o + 8]), infl));
            } catch (RuntimeException ex) {
                bad++;
                System.err.println("Rresht i prishur u kalua: " + line);
            }
        }
        if (bad > 0) {
            JOptionPane.showMessageDialog(null, bad + " rresht në " + PROFILES_FILE + " ishin të prishur dhe u kaluan.",
                    "Kujdes", JOptionPane.WARNING_MESSAGE);
        }
    }

    private static void saveProfilesToFile() {
        try (PrintWriter out = new PrintWriter(new OutputStreamWriter(new FileOutputStream(PROFILES_FILE), StandardCharsets.UTF_8))) {
            for (PersonProfile p : allProfiles) {
                out.printf(Locale.US, "%s,%s,%.2f,%d,%d,%.2f,%.2f,%.2f,%.2f,%b,%.2f%n",
                        p.owner.replace(",", " "), p.name.replace(",", " "),
                        p.salary, p.currentAge, p.retirementAge,
                        p.startSavings, p.contributionPercent, p.salaryGrowth,
                        p.customReturnPercent, p.constantInflation, p.inflationPercent);
            }
        } catch (IOException e) {
            reportIoError("Nuk u ruajt " + PROFILES_FILE, e);
        }
    }

    static class AreaChartPanel extends JPanel {
        private YearRow[] rows = new YearRow[0];
        private Scenario[] scenarios = new Scenario[0];
        private boolean showReal = false;
        private int hoverIndex = -1;

        private final Color[] colors = {
                new Color(37, 99, 235),
                new Color(5, 150, 105),
                new Color(220, 38, 38),
                new Color(124, 58, 237)
        };

        AreaChartPanel() {
            setBackground(BG_CARD);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(BORDER_COLOR),
                    new EmptyBorder(8, 8, 8, 8)));
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    updateHover(e.getX());
                }
            });
        }

        void setData(YearRow[] rows, Scenario[] scenarios) {
            this.rows = rows;
            this.scenarios = scenarios;
            this.hoverIndex = -1;
            repaint();
        }

        void setShowReal(boolean showReal) {
            this.showReal = showReal;
            repaint();
        }

        private void updateHover(int mouseX) {
            if (rows == null || rows.length == 0) return;
            int padL = 82, padR = 28;
            int plotW = Math.max(1, getWidth() - padL - padR);
            int idx = (int) Math.round(((double) (mouseX - padL) / plotW) * Math.max(1, rows.length - 1));
            idx = Math.max(0, Math.min(rows.length - 1, idx));
            if (idx != hoverIndex) {
                hoverIndex = idx;
                repaint();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            int padL = 82, padR = 28, padT = 46, padB = 46;

            g2.setColor(BG_CARD);
            g2.fillRect(0, 0, w, h);

            if (rows == null || rows.length == 0 || scenarios.length == 0) {
                g2.setColor(Color.DARK_GRAY);
                g2.drawString("Nuk ka të dhëna për grafik.", padL, padT + 20);
                return;
            }

            double maxVal = 1.0;
            for (YearRow r : rows) {
                for (double b : (showReal ? r.realBalances : r.balances)) {
                    if (b > maxVal) maxVal = b;
                }
            }

            int plotW = Math.max(1, w - padL - padR);
            int plotH = Math.max(1, h - padT - padB);

            g2.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            for (int i = 0; i <= 4; i++) {
                int y = padT + plotH - (int) (i / 4.0 * plotH);
                g2.setColor(new Color(226, 232, 240));
                g2.drawLine(padL, y, padL + plotW, y);
                g2.setColor(new Color(71, 85, 105));
                g2.drawString(String.format("%,.0f €", maxVal * i / 4.0), 8, y + 4);
            }

            int n = rows.length;
            for (int i = 0; i < scenarios.length; i++) {
                Color c = colors[i % colors.length];
                Polygon area = new Polygon();
                area.addPoint(padL, padT + plotH);

                int[] xs = new int[n];
                int[] ys = new int[n];
                for (int y = 0; y < n; y++) {
                    double val = showReal ? rows[y].realBalances[i] : rows[y].balances[i];
                    xs[y] = padL + (int) ((double) y / Math.max(1, n - 1) * plotW);
                    ys[y] = padT + plotH - (int) (val / maxVal * plotH);
                    area.addPoint(xs[y], ys[y]);
                }
                area.addPoint(xs[n - 1], padT + plotH);

                g2.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 26));
                g2.fill(area);

                g2.setColor(c);
                g2.setStroke(new BasicStroke(2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawPolyline(xs, ys, n);

                g2.fillRoundRect(padL + i * 175, 12, 14, 14, 4, 4);
                g2.setColor(PRIMARY);
                g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                g2.drawString(scenarios[i].name, padL + i * 175 + 20, 24);
            }

            g2.setColor(PRIMARY);
            g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
            g2.drawString("Mosha " + rows[0].age, padL, h - 14);
            g2.drawString("Mosha " + rows[n - 1].age, padL + plotW - 65, h - 14);

            if (hoverIndex >= 0 && hoverIndex < n) {
                YearRow r = rows[hoverIndex];
                double[] vals = showReal ? r.realBalances : r.balances;
                int hx = padL + (int) ((double) hoverIndex / Math.max(1, n - 1) * plotW);
                g2.setColor(new Color(148, 163, 184));
                g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{5f}, 0));
                g2.drawLine(hx, padT, hx, padT + plotH);

                int boxW = 250, boxH = 26 + scenarios.length * 18;
                int bx = Math.min(w - boxW - 12, hx + 12);
                int by = padT + 10;

                g2.setColor(new Color(15, 23, 42, 235));
                g2.fillRoundRect(bx, by, boxW, boxH, 10, 10);

                g2.setColor(Color.WHITE);
                g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                g2.drawString("Viti " + r.year + " • Mosha " + r.age + (r.crisisYear ? " [KRIZË]" : ""), bx + 10, by + 18);

                g2.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
                for (int i = 0; i < scenarios.length; i++) {
                    g2.setColor(colors[i % colors.length].brighter());
                    g2.drawString(String.format("%s: %,.0f €", scenarios[i].name, vals[i]),
                            bx + 10, by + 36 + i * 18);
                }
            }
        }
    }

    private static void showStartChoiceDialog() {
        loadAccountsFromFile();
        loadProfilesFromFile();

        JDialog choice = new JDialog((Frame) null, "Mirësevini në Trusti", true);
        choice.setSize(410, 185);
        choice.setLocationRelativeTo(null);
        choice.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        choice.setLayout(new BorderLayout(10, 10));

        JLabel lbl = new JLabel("Zgjidhni opsionin për të vazhduar:", SwingConstants.CENTER);
        lbl.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        choice.add(lbl, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 14));
        JButton btnLogin = styleButton("Log in", ACCENT, Color.WHITE);
        JButton btnSignup = styleButton("Hap llogari / Sign up", ACCENT_GREEN, Color.WHITE);
        JButton btnExit = styleButton("Dil", new Color(100, 116, 139), Color.WHITE);

        btnLogin.addActionListener(e -> {
            choice.dispose();
            showLoginDialog();
        });
        btnSignup.addActionListener(e -> {
            choice.dispose();
            showSignupDialog();
        });
        btnExit.addActionListener(e -> System.exit(0));

        buttons.add(btnLogin);
        buttons.add(btnSignup);
        buttons.add(btnExit);
        choice.add(buttons, BorderLayout.SOUTH);
        choice.setVisible(true);
    }

    private static boolean userHasProfiles(UserAccount acc) {
        for (PersonProfile p : allProfiles) {
            if (p.owner.equals(acc.username)) return true;
        }
        return false;
    }

    private static void openMainWindow(UserAccount acc) {
        PersonProfile prof = null;
        if (!userHasProfiles(acc)) {
            prof = promptProfilePopup(acc, acc.username);
            if (prof == null) {
                showStartChoiceDialog();
                return;
            }
        }
        new Pension(acc, prof).setVisible(true);
    }

    private static void showLoginDialog() {
        JDialog dialog = new JDialog((Frame) null, "Log in - Trusti", true);
        dialog.setSize(410, 235);
        dialog.setLocationRelativeTo(null);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.setLayout(new BorderLayout(8, 8));

        JPanel form = new JPanel(new GridLayout(3, 2, 8, 10));
        form.setBorder(new EmptyBorder(16, 16, 8, 16));

        JTextField txtUser = new JTextField();
        JTextField txtContact = new JTextField();
        JPasswordField txtPass = new JPasswordField();

        form.add(new JLabel("Emri i përdoruesit:"));
        form.add(txtUser);
        form.add(new JLabel("Email / tel (opsionale):"));
        form.add(txtContact);
        form.add(new JLabel("Fjalëkalimi:"));
        form.add(txtPass);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 10));
        JButton btnSubmit = styleButton("Kyçu", ACCENT, Color.WHITE);
        JButton btnBack = styleButton("Kthehu", new Color(100, 116, 139), Color.WHITE);

        btnSubmit.addActionListener(e -> {
            String u = txtUser.getText().trim();
            String c = txtContact.getText().trim();
            String pass = new String(txtPass.getPassword());

            if (u.isEmpty() || pass.isEmpty()) {
                JOptionPane.showMessageDialog(dialog, "Shkruani emrin e përdoruesit dhe fjalëkalimin.",
                        "Kujdes", JOptionPane.WARNING_MESSAGE);
                return;
            }

            for (UserAccount acc : accounts) {
                boolean userMatches = acc.username.equalsIgnoreCase(u) || acc.contact.equalsIgnoreCase(u);
                boolean contactMatches = c.isEmpty() || acc.contact.equalsIgnoreCase(c);
                if (userMatches && contactMatches && acc.checkPassword(pass)) {
                    dialog.dispose();
                    openMainWindow(acc);
                    return;
                }
            }
            JOptionPane.showMessageDialog(dialog,
                    "Të dhënat e hyrjes nuk përputhen (kontrolloni përdoruesin, kontaktin ose fjalëkalimin).",
                    "Gabim hyrjeje", JOptionPane.ERROR_MESSAGE);
        });

        btnBack.addActionListener(e -> {
            dialog.dispose();
            showStartChoiceDialog();
        });

        buttons.add(btnSubmit);
        buttons.add(btnBack);
        dialog.add(form, BorderLayout.CENTER);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    private static void showSignupDialog() {
        JDialog dialog = new JDialog((Frame) null, "Hap llogari - Trusti", true);
        dialog.setSize(430, 275);
        dialog.setLocationRelativeTo(null);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.setLayout(new BorderLayout(8, 8));

        JPanel form = new JPanel(new GridLayout(4, 2, 8, 10));
        form.setBorder(new EmptyBorder(16, 16, 8, 16));

        JTextField txtUser = new JTextField();
        JTextField txtContact = new JTextField();
        JPasswordField txtPass = new JPasswordField();
        JPasswordField txtPassConfirm = new JPasswordField();

        form.add(new JLabel("Emri i përdoruesit:"));
        form.add(txtUser);
        form.add(new JLabel("Email ose nr. telefoni:"));
        form.add(txtContact);
        form.add(new JLabel("Fjalëkalimi:"));
        form.add(txtPass);
        form.add(new JLabel("Përsërit fjalëkalimin:"));
        form.add(txtPassConfirm);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 10));
        JButton btnCreate = styleButton("Krijo llogarinë", ACCENT_GREEN, Color.WHITE);
        JButton btnBack = styleButton("Kthehu", new Color(100, 116, 139), Color.WHITE);

        btnCreate.addActionListener(e -> {
            String u = txtUser.getText().trim();
            String c = txtContact.getText().trim();
            String pass = new String(txtPass.getPassword());
            String pass2 = new String(txtPassConfirm.getPassword());

            if (u.isEmpty() || c.isEmpty() || pass.isEmpty() || pass2.isEmpty()) {
                JOptionPane.showMessageDialog(dialog, "Plotësoni të gjitha fushat.",
                        "Kujdes", JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (pass.length() < 6) {
                JOptionPane.showMessageDialog(dialog, "Fjalëkalimi duhet të ketë të paktën 6 karaktere.",
                        "Kujdes", JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (!pass.equals(pass2)) {
                JOptionPane.showMessageDialog(dialog, "Fjalëkalimet nuk përputhen.",
                        "Kujdes", JOptionPane.WARNING_MESSAGE);
                return;
            }
            for (UserAccount acc : accounts) {
                if (acc.username.equalsIgnoreCase(u)) {
                    JOptionPane.showMessageDialog(dialog, "Ky emër përdoruesi ekziston tashmë.",
                            "Kujdes", JOptionPane.WARNING_MESSAGE);
                    return;
                }
            }

            UserAccount newAcc = UserAccount.create(u, c, pass);
            accounts.add(newAcc);
            saveAccountsToFile();

            dialog.dispose();
            openMainWindow(newAcc);
        });

        btnBack.addActionListener(e -> {
            dialog.dispose();
            showStartChoiceDialog();
        });

        buttons.add(btnCreate);
        buttons.add(btnBack);
        dialog.add(form, BorderLayout.CENTER);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    private static PersonProfile promptProfilePopup(UserAccount user, String defaultName) {
        JTextField fName = new JTextField(defaultName);
        JTextField fSalary = new JTextField();
        JTextField fAge = new JTextField();
        JTextField fRetAge = new JTextField();
        JTextField fSavings = new JTextField();
        JTextField fContrib = new JTextField();
        JTextField fGrowth = new JTextField();
        JTextField fCustomRet = new JTextField();
        JComboBox<String> fInf = new JComboBox<>(new String[]{
                "Inflacion i njejtë çdo vit",
                "Inflacion që rritet çdo vit"
        });
        JTextField fInflation = new JTextField(String.valueOf(DEFAULT_INFLATION));

        JPanel panel = new JPanel(new GridLayout(10, 2, 8, 8));
        panel.add(new JLabel("Emri i personit:"));
        panel.add(fName);
        panel.add(new JLabel("Sa është rroga juaj mujore bruto (EUR)?"));
        panel.add(fSalary);
        panel.add(new JLabel("Sa vjeç jeni tani (18 - 69)?"));
        panel.add(fAge);
        panel.add(new JLabel("Në çfarë moshe doni të dilni në pension?"));
        panel.add(fRetAge);
        panel.add(new JLabel("Sa keni aktualisht në fond (EUR)?"));
        panel.add(fSavings);
        panel.add(new JLabel("Përqindja e kontributit (10 - 30)?"));
        panel.add(fContrib);
        panel.add(new JLabel("Rritja vjetore e rrogës (%)?"));
        panel.add(fGrowth);
        panel.add(new JLabel("Skenari 4 — sa % fiton fondi në vit?"));
        panel.add(fCustomRet);
        panel.add(new JLabel("Zgjidhni modelin e inflacionit:"));
        panel.add(fInf);
        panel.add(new JLabel("Inflacioni bazë % (p.sh. 3):"));
        panel.add(fInflation);

        while (true) {
            int res = JOptionPane.showConfirmDialog(null, panel,
                    "Plotësoni të dhënat — " + user.username,
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (res != JOptionPane.OK_OPTION) return null;
            try {
                String name = fName.getText().trim();
                if (name.isEmpty()) name = user.username;
                return parseProfile(user.username, name, fSalary.getText(), fAge.getText(), fRetAge.getText(),
                        fSavings.getText(), fContrib.getText(), fGrowth.getText(), fCustomRet.getText(),
                        fInf.getSelectedIndex() == 0, fInflation.getText());
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(null, ex.getMessage(),
                        "Të dhëna të pavlefshme", JOptionPane.WARNING_MESSAGE);
            }
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        SwingUtilities.invokeLater(() -> {
            try {
                for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                    if ("Nimbus".equals(info.getName())) {
                        UIManager.setLookAndFeel(info.getClassName());
                        break;
                    }
                }
            } catch (Exception e) {
                System.err.println("Nimbus nuk u ngarkua, përdoret stili standard: " + e);
            }
            showStartChoiceDialog();
        });
    }
}
