package com.tahanerino.sculpt3d;

import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Point3D;
import javafx.geometry.Pos;
import javafx.scene.AmbientLight;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.PointLight;
import javafx.scene.Scene;
import javafx.scene.SubScene;
import javafx.scene.SceneAntialiasing;
import javafx.scene.control.*;
import javafx.scene.control.cell.CheckBoxListCell;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Box;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public class App extends Application {

    private enum Mode { SCULPT, DRAW, POLYGON, PUSHPULL, ERASE, PAINT, FILL, TRANSFORM }

    private static final int TEXTURE_SIZE = 512;
    private static final int SPHERE_SUBDIVISIONS = 5;

    private final Group meshRoot = new Group();
    private final Map<Node, SceneObject> objectByNode = new HashMap<>();
    private final ObservableList<SceneObject> allObjects = FXCollections.observableArrayList();
    private final CameraRig cameraRig = new CameraRig();
    private final SculptTool sculptTool = new SculptTool();
    private final PaintTool paintTool = new PaintTool();
    private final DrawExtrudeTool drawTool = new DrawExtrudeTool();
    private final PolygonTool polygonTool = new PolygonTool();
    private final PushPullTool pushPullTool = new PushPullTool();
    private final ShapeTool shapeTool = new ShapeTool();
    private final StringBuilder typedValue = new StringBuilder();
    private PolyModel hoverModel;
    private int hoverFaceIndex = -1;
    private PolyModel eraseModel;
    private final java.util.Set<Integer> eraseSelection = new java.util.HashSet<>();
    private final Map<Mode, ToggleButton> modeButtons = new HashMap<>();
    private final Map<ShapeTool.Shape, ToggleButton> shapeButtons = new HashMap<>();
    private final Map<PolygonTool.DrawPlane, ToggleButton> planeButtons = new HashMap<>();
    private Label planeIndicator;
    private Label valueBox;
    private CheckBox followFacesBox;
    private ViewProjector projector;
    private int polygonModelCounter = 0;
    private Group root3d;
    private final UndoManager undoManager = new UndoManager();

    private Group groundGroup;
    private Mode mode = Mode.SCULPT;
    private double lastX, lastY;
    private Label statusLabel;
    private int sphereCounter = 0;
    private int shapeCounter = 0;

    private EditableMesh strokeMesh;
    private Vec3 strokeLastPoint;
    private double[] strokeUndoBefore;
    private EditableMesh pendingSculptMesh;
    private Vec3 pendingSculptPoint;

    private Stage stage;
    private String ioMessage = "";

    private EditableMesh paintStrokeMesh;
    private int[] paintUndoBefore;

    private SceneObject selectedMesh;
    private final List<SceneObject> selection = new ArrayList<>();
    private boolean syncingList = false;
    private Label selectionLabel;
    private ListView<SceneObject> objectList;
    private Slider tx, ty, tz, rx, ry, rz, sx, sy, sz;
    private boolean syncingSliders = false;
    private SceneObject pendingTransformMesh;
    private double[] pendingTransformBefore;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        root3d = new Group();
        root3d.getChildren().add(cameraRig.node);
        root3d.getChildren().add(buildLights());
        root3d.getChildren().add(buildGround());
        root3d.getChildren().add(meshRoot);
        root3d.getChildren().add(drawTool.getPreviewGroup());
        root3d.getChildren().add(polygonTool.getPreviewGroup());
        root3d.getChildren().add(shapeTool.getPreviewGroup());
        root3d.getChildren().add(buildAxes());

        spawnSphere();

        SubScene subScene = new SubScene(root3d, 1024, 720, true, SceneAntialiasing.BALANCED);
        subScene.setFill(Color.web("#1c1e22"));
        subScene.setCamera(cameraRig.camera);
        projector = new ViewProjector(cameraRig, subScene);
        polygonTool.setProjector(projector);
        shapeTool.setProjector(projector);

        StackPane viewportWrapper = new StackPane(subScene);
        subScene.widthProperty().bind(viewportWrapper.widthProperty());
        subScene.heightProperty().bind(viewportWrapper.heightProperty());

        wireMouseAndScroll(subScene);

        BorderPane layout = new BorderPane();
        layout.setCenter(viewportWrapper);
        layout.setTop(buildModeBar());
        layout.setRight(buildSettingsPanel());
        statusLabel = new Label();
        statusLabel.setPadding(new Insets(6, 10, 6, 10));
        layout.setBottom(statusLabel);
        updateStatus();

        Scene scene = new Scene(layout, 1360, 800);
        wireKeyboardShortcuts(scene);
        stage.setTitle("Sculpt3D");
        stage.setScene(scene);
        stage.show();
        startFrameLoop();
    }

    private void startFrameLoop() {
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                applyPendingSculpt();
                for (SceneObject obj : allObjects) {
                    if (obj instanceof EditableMesh mesh) mesh.flushToGpu();
                }
            }
        }.start();
    }

    private Group buildLights() {
        Group g = new Group();
        AmbientLight ambient = new AmbientLight(Color.color(0.35, 0.35, 0.38));
        PointLight key = new PointLight(Color.color(0.9, 0.88, 0.85));
        key.setTranslateX(-8); key.setTranslateY(-12); key.setTranslateZ(-10);
        PointLight fill = new PointLight(Color.color(0.35, 0.4, 0.5));
        fill.setTranslateX(10); fill.setTranslateY(4); fill.setTranslateZ(8);
        g.getChildren().addAll(ambient, key, fill);
        return g;
    }

    // Draw an opaque floor at y = 0, with up as -y (JavaFX y axis down)
    private Group buildAxes() {
        Group axes = new Group();
        axes.setMouseTransparent(true);
        String[] colours = {"#ff4d4d", "#4cd964", "#4d8dff"};
        Vec3[] dirs = {new Vec3(3, 0, 0), new Vec3(0, -3, 0), new Vec3(0, 0, 3)};
        for (int k = 0; k < 3; k++) {
            MeshView line = new MeshView(TubeMesh.build(List.<Vec3[]>of(new Vec3[]{new Vec3(0, -0.01, 0), dirs[k].add(new Vec3(0, -0.01, 0))}), 0.02));
            line.setMaterial(new PhongMaterial(Color.web(colours[k])));
            line.setCullFace(CullFace.NONE);
            axes.getChildren().add(line);
        }
        return axes;
    }

    private Group buildGround() {
        Box ground = new Box(60, 0.02, 60);
        ground.setTranslateY(0.01);
        PhongMaterial mat = new PhongMaterial(Color.web("#2a2d33"));
        mat.setSpecularColor(Color.web("#111111"));
        ground.setMaterial(mat);
        ground.setCullFace(CullFace.BACK);

        Group grid = new Group();
        grid.setMouseTransparent(true);
        PhongMaterial minor = new PhongMaterial(Color.web("#383c44"));
        PhongMaterial major = new PhongMaterial(Color.web("#4a505a"));
        for (int i = -10; i <= 10; i++) {
            PhongMaterial m = i % 5 == 0 ? major : minor;
            Box alongX = new Box(20, 0.004, 0.02);
            alongX.setTranslateY(-0.002);
            alongX.setTranslateZ(i);
            alongX.setMaterial(m);
            Box alongZ = new Box(0.02, 0.004, 20);
            alongZ.setTranslateY(-0.002);
            alongZ.setTranslateX(i);
            alongZ.setMaterial(m);
            grid.getChildren().addAll(alongX, alongZ);
        }
        groundGroup = new Group(ground, grid);
        groundGroup.setMouseTransparent(true);
        return groundGroup;
    }

    private void spawnSphere() {
        EditableMesh mesh = IcoSphereBuilder.build(2.0, SPHERE_SUBDIVISIONS, TEXTURE_SIZE);
        for (Vec3 p : mesh.positions) p.y -= 2.0;
        mesh.rebuildAll();
        mesh.label = "Sphere " + (++sphereCounter);
        registerNewMesh(mesh);
    }

    private void addMeshToScene(SceneObject mesh) {
        for (Node view : mesh.getPickables()) objectByNode.put(view, mesh);
        if (!meshRoot.getChildren().contains(mesh.getNode())) meshRoot.getChildren().add(mesh.getNode());
        if (!allObjects.contains(mesh)) allObjects.add(mesh);
    }

    private void removeMeshFromScene(SceneObject mesh) {
        for (Node view : mesh.getPickables()) objectByNode.remove(view);
        meshRoot.getChildren().remove(mesh.getNode());
        allObjects.remove(mesh);
        if (selection.remove(mesh)) {
            mesh.setSelected(false);
            if (selectedMesh == mesh) selectedMesh = selection.isEmpty() ? null : selection.get(selection.size() - 1);
            selectionChanged();
        }
    }

    private void registerNewMesh(SceneObject mesh) {
        addMeshToScene(mesh);
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() { removeMeshFromScene(mesh); }
            @Override public void redo() { addMeshToScene(mesh); }
        });
    }

    private void wireMouseAndScroll(SubScene subScene) {
        subScene.setOnMousePressed(this::onPressed);
        subScene.setOnMouseDragged(this::onDragged);
        subScene.setOnMouseReleased(e -> {
            applyPendingSculpt();
            finalizeSculptStroke();
            finalizePaintStroke();
            strokeMesh = null;
            strokeLastPoint = null;
        });
        subScene.setOnScroll(this::onScroll);
        subScene.setOnMouseMoved(e -> {
            if (mode == Mode.POLYGON) {
                if (shapeTool.hasAnchor()) {
                    shapeTool.hover(projector.ray(e.getX(), e.getY()), e.isShiftDown());
                } else {
                    PolygonTool.Snap snap = resolvePolygonSnap(e);
                    polygonTool.setHover(snap);
                    boolean faceTarget = snap != null && !polygonTool.hasPoints() && polygonTool.isFollowFaces()
                            && snap.kind == PolygonTool.SnapKind.SURFACE && snap.model != null && snap.face >= 0;
                    if (faceTarget) hoverFace(e.getPickResult(), false);
                    else clearHoverFace();
                }
                updateStatus();
            } else if (mode == Mode.PUSHPULL) {
                if (pushPullTool.isActive()) pushPullTool.drag(projector.ray(e.getX(), e.getY()));
                else hoverFace(e.getPickResult(), false);
                updateStatus();
            } else if (mode == Mode.ERASE) {
                hoverErase(e.getPickResult(), e.isShiftDown(), e.isShortcutDown());
                updateStatus();
            }
        });
    }

    private void wireKeyboardShortcuts(Scene scene) {
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN),
                () -> {
                    if (mode == Mode.POLYGON && polygonTool.hasPoints()) polygonTool.removeLast();
                    else if (pushPullTool.isActive()) pushPullTool.cancel();
                    else {
                        clearEraseSelection();
                        undoManager.undo();
                    }
                    syncTransformSliders();
                    updateStatus();
                });
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN),
                () -> { undoManager.redo(); syncTransformSliders(); });
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.Y, KeyCombination.SHORTCUT_DOWN),
                () -> { undoManager.redo(); syncTransformSliders(); });
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN), this::importObj);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN), this::exportObj);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.J, KeyCombination.SHORTCUT_DOWN), this::mergeSelected);
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getTarget() instanceof TextInputControl) return;
            if (mode == Mode.PUSHPULL && pushPullTool.isActive()) {
                switch (e.getCode()) {
                    case ENTER -> confirmPushPull();
                    case ESCAPE -> pushPullTool.cancel();
                    case BACK_SPACE -> pushPullTool.backspace();
                    default -> {
                        if (!e.getText().isEmpty()) pushPullTool.type(e.getText().charAt(0));
                    }
                }
                updateStatus();
                e.consume();
                return;
            }
            if (mode == Mode.POLYGON) {
                String text = e.getText();
                if (!e.isShortcutDown() && !text.isEmpty()
                        && (Character.isDigit(text.charAt(0)) || ".,-<".indexOf(text.charAt(0)) >= 0)) {
                    typedValue.append(text.charAt(0));
                    updateStatus();
                    e.consume();
                    return;
                }
                boolean handled = true;
                switch (e.getCode()) {
                    case ENTER -> {
                        if (typedValue.length() > 0) applyTypedValue();
                        else if (shapeTool.shape == ShapeTool.Shape.FREEFORM) closePolygon();
                    }
                    case BACK_SPACE -> {
                        if (typedValue.length() > 0) typedValue.setLength(typedValue.length() - 1);
                        else polygonTool.removeLast();
                    }
                    case ESCAPE -> {
                        if (typedValue.length() > 0) typedValue.setLength(0);
                        else if (shapeTool.hasAnchor()) shapeTool.cancel();
                        else if (polygonTool.hasPoints()) polygonTool.cancel();
                        else activateMode(Mode.TRANSFORM);
                    }
                    default -> handled = false;
                }
                if (handled) {
                    updateStatus();
                    e.consume();
                    return;
                }
            }
            if (mode == Mode.ERASE && !e.isShortcutDown()) {
                boolean handled = true;
                switch (e.getCode()) {
                    case DELETE, BACK_SPACE, ENTER -> deleteEraseSelection();
                    case F -> flipEraseSelection();
                    case ESCAPE -> {
                        if (!eraseSelection.isEmpty()) clearEraseSelection();
                        else activateMode(Mode.TRANSFORM);
                    }
                    default -> handled = false;
                }
                if (handled) {
                    updateStatus();
                    e.consume();
                    return;
                }
            }
            if (!e.isShortcutDown() && !e.isAltDown() && handleToolShortcut(e.getCode())) {
                e.consume();
                return;
            }
            if (e.isAltDown() && !e.isShortcutDown()) {
                switch (e.getCode()) {
                    case DIGIT1 -> { cameraRig.setView(0, -89); e.consume(); return; }
                    case DIGIT2 -> { cameraRig.setView(0, 0); e.consume(); return; }
                    case DIGIT3 -> { cameraRig.setView(-90, 0); e.consume(); return; }
                    case DIGIT4 -> { cameraRig.setView(-35, -30); e.consume(); return; }
                    default -> { }
                }
            }
            if (e.getCode() == KeyCode.HOME) {
                frameView();
                e.consume();
                return;
            }
            if (e.isShortcutDown()) return;
            switch (e.getCode()) {
                case ESCAPE -> {
                    if (mode != Mode.TRANSFORM) activateMode(Mode.TRANSFORM);
                    else selectMesh(null);
                    e.consume();
                }
                case DELETE -> { deleteSelected(); e.consume(); }
                case H -> {
                    if (e.isAltDown()) showAll(); else hideSelected();
                    e.consume();
                }
                default -> { }
            }
        });
    }

    private void onPressed(MouseEvent e) {
        lastX = e.getSceneX();
        lastY = e.getSceneY();
        if (e.getButton() == MouseButton.PRIMARY) {
            applyPendingSculpt();
            finalizeSculptStroke();
            strokeMesh = null;
            strokeLastPoint = null;
            paintStrokeMesh = null;
            handleToolAction(e);
        }
    }

    private void onDragged(MouseEvent e) {
        double dx = e.getSceneX() - lastX;
        double dy = e.getSceneY() - lastY;
        lastX = e.getSceneX();
        lastY = e.getSceneY();

        if (e.getButton() == MouseButton.SECONDARY) {
            if (e.isShiftDown()) cameraRig.pan(dx, dy); else cameraRig.orbit(dx, dy);
        } else if (e.getButton() == MouseButton.MIDDLE) {
            cameraRig.pan(dx, dy);
        } else if (e.getButton() == MouseButton.PRIMARY) {
            handleToolAction(e);
        }
    }

    private void onScroll(ScrollEvent e) {
        cameraRig.zoom(e.getDeltaY() > 0 ? 1 : -1);
    }

    private void handleToolAction(MouseEvent e) {
        if (mode == Mode.PUSHPULL) {
            if (e.getEventType() == MouseEvent.MOUSE_DRAGGED) {
                if (pushPullTool.isActive()) pushPullTool.drag(projector.ray(e.getX(), e.getY()));
            } else if (pushPullTool.isActive()) {
                confirmPushPull();
            } else {
                PickResult pick = e.getPickResult();
                if (pick != null && objectByNode.get(pick.getIntersectedNode()) instanceof PolyModel poly) {
                    int face = poly.faceAtTriangle(pick.getIntersectedFace());
                    if (pushPullTool.begin(poly, face, projector.ray(e.getX(), e.getY()))) hoverModel = null;
                }
            }
            updateStatus();
            return;
        }
        if (mode == Mode.ERASE) {
            if (e.getEventType() != MouseEvent.MOUSE_PRESSED) return;
            PickResult pick = e.getPickResult();
            if (pick != null && objectByNode.get(pick.getIntersectedNode()) instanceof PolyModel poly) {
                int face = poly.faceAtTriangle(pick.getIntersectedFace());
                if (face >= 0) {
                    java.util.Set<Integer> target = eraseTargets(poly, face, e.isShiftDown(), e.isShortcutDown());
                    if (e.getClickCount() >= 2) {
                        clearEraseSelection();
                        eraseFaces(poly, target);
                    } else {
                        selectForErase(poly, target, !e.isShiftDown() && !e.isShortcutDown());
                    }
                }
            } else if (!e.isShiftDown() && !e.isShortcutDown()) {
                clearEraseSelection();
            }
            updateStatus();
            return;
        }
        if (mode == Mode.POLYGON && shapeTool.shape != ShapeTool.Shape.FREEFORM) {
            if (e.getEventType() != MouseEvent.MOUSE_PRESSED) return;
            if (!shapeTool.hasAnchor()) {
                PolygonTool.Snap snap = resolvePolygonSnap(e);
                if (snap != null && snap.kind != PolygonTool.SnapKind.CLOSE) {
                    shapeTool.setAnchor(snap, polygonTool.planeFor(snap));
                    polygonTool.setHover(null);
                }
            } else {
                shapeTool.hover(projector.ray(e.getX(), e.getY()), e.isShiftDown());
                List<Vec3> pts = shapeTool.outline();
                if (pts != null) commitShape(pts);
            }
            updateStatus();
            return;
        }
        if (mode == Mode.POLYGON) {
            if (e.getEventType() != MouseEvent.MOUSE_PRESSED) return;
            PolygonTool.Snap snap = resolvePolygonSnap(e);
            if (polygonTool.place(snap, e.isAltDown())) closePolygon();
            polygonTool.setHover(resolvePolygonSnap(e));
            updateStatus();
            return;
        }
        PickResult pick = e.getPickResult();
        if (mode == Mode.TRANSFORM) {
            if (e.getEventType() != MouseEvent.MOUSE_PRESSED) return;
            SceneObject hit = pick == null ? null : objectByNode.get(pick.getIntersectedNode());
            if (e.isShortcutDown() || e.isShiftDown()) {
                if (hit != null) toggleSelect(hit);
            } else {
                selectMesh(hit);
            }
            return;
        }
        if (mode == Mode.DRAW) {
            Vec3[] ray = projector.ray(e.getX(), e.getY());
            Vec3 hit = PolygonTool.intersectPlane(ray[0], ray[1], new Vec3(0, 0, 0), new Vec3(0, 1, 0));
            if (hit != null) {
                drawTool.addPoint(new Point3D(hit.x, 0, hit.z));
                updateStatus();
            }
            return;
        }
        if (pick == null || pick.getIntersectedNode() == null) return;

        switch (mode) {
            case SCULPT -> {
                if (objectByNode.get(pick.getIntersectedNode()) instanceof EditableMesh mesh) {
                    Point3D p = pick.getIntersectedPoint();
                    pendingSculptMesh = mesh;
                    pendingSculptPoint = new Vec3(p.getX(), p.getY(), p.getZ());
                }
            }
            case PAINT -> {
                if (objectByNode.get(pick.getIntersectedNode()) instanceof EditableMesh mesh && pick.getIntersectedTexCoord() != null) {
                    if (paintStrokeMesh != mesh) {
                        paintUndoBefore = mesh.snapshotTexturePixels();
                        paintStrokeMesh = mesh;
                    }
                    paintTool.paintAt(mesh, pick.getIntersectedTexCoord().getX(), pick.getIntersectedTexCoord().getY());
                }
            }
            case FILL -> {
                SceneObject target = objectByNode.get(pick.getIntersectedNode());
                if (target instanceof PolyModel poly) {
                    Color before = poly.getFaceColor();
                    Color after = paintTool.color;
                    poly.setFaceColor(after);
                    undoManager.push(new UndoManager.Action() {
                        @Override public void undo() { poly.setFaceColor(before); }
                        @Override public void redo() { poly.setFaceColor(after); }
                    });
                } else if (target instanceof EditableMesh mesh) {
                    int[] before = mesh.snapshotTexturePixels();
                    paintTool.fillAll(mesh);
                    int[] after = mesh.snapshotTexturePixels();
                    undoManager.push(new UndoManager.Action() {
                        @Override public void undo() { mesh.restoreTexturePixels(before); }
                        @Override public void redo() { mesh.restoreTexturePixels(after); }
                    });
                }
            }
            default -> { }
        }
    }

    private PolygonTool.Snap resolvePolygonSnap(MouseEvent e) {
        Vec3 surface = null;
        PolyModel surfaceModel = null;
        int surfaceFace = -1;
        PickResult pick = e.getPickResult();
        if (pick != null && pick.getIntersectedNode() != null) {
            SceneObject obj = objectByNode.get(pick.getIntersectedNode());
            if (obj != null) {
                Point3D p = pick.getIntersectedPoint();
                surface = obj.toWorld(new Vec3(p.getX(), p.getY(), p.getZ()));
                if (obj instanceof PolyModel poly) {
                    surfaceModel = poly;
                    surfaceFace = poly.faceAtTriangle(pick.getIntersectedFace());
                }
            }
        }
        List<PolyModel> models = new ArrayList<>();
        for (SceneObject obj : allObjects) {
            if (obj instanceof PolyModel poly && poly.getNode().isVisible()) models.add(poly);
        }
        return polygonTool.resolve(e.getX(), e.getY(), surface, surfaceModel, surfaceFace, e.isAltDown(), models);
    }

    private void hoverFace(PickResult pick, boolean danger) {
        PolyModel model = null;
        int face = -1;
        if (pick != null && objectByNode.get(pick.getIntersectedNode()) instanceof PolyModel poly) {
            model = poly;
            face = poly.faceAtTriangle(pick.getIntersectedFace());
        }
        if (hoverModel != null && hoverModel != model) hoverModel.setHighlight(-1);
        hoverModel = model;
        hoverFaceIndex = face;
        if (model != null) model.setHighlight(face, danger);
    }

    private void commitShape(List<Vec3> pts) {
        PolygonTool.Snap anchor = shapeTool.getAnchor();
        boolean onFace = polygonTool.isFollowFaces()
                && anchor.kind == PolygonTool.SnapKind.SURFACE && anchor.model != null && anchor.face >= 0;
        List<PolygonTool.Snap> snaps = new ArrayList<>();
        for (int i = 0; i < pts.size(); i++) {
            boolean cornerAnchor = shapeTool.shape == ShapeTool.Shape.RECTANGLE || shapeTool.shape == ShapeTool.Shape.TRIANGLE;
            if (i == 0 && cornerAnchor) snaps.add(anchor);
            else snaps.add(PolygonTool.freeSnap(pts.get(i), anchor.model, onFace ? anchor.face : -1));
        }
        shapeTool.cancel();
        polygonTool.placeAll(snaps);
        closePolygon();
        if (polygonTool.hasPoints()) polygonTool.cancel();
    }

    private void applyTypedValue() {
        String value = typedValue.toString();
        typedValue.setLength(0);
        if (shapeTool.shape == ShapeTool.Shape.FREEFORM) {
            try {
                int at = value.indexOf('<');
                double length = Double.parseDouble((at >= 0 ? value.substring(0, at) : value).trim());
                Double angle = at >= 0 ? Double.parseDouble(value.substring(at + 1).trim()) : null;
                PolygonTool.Snap snap = polygonTool.pointAtDistance(length, angle);
                if (snap == null) setIoMessage("Place a vertex first, then type length or length<angle (e.g. 2.5<30)");
                else polygonTool.place(snap);
            } catch (NumberFormatException ex) {
                setIoMessage("Type a length (2.5) or length<angle (2.5<30)");
            }
        } else if (shapeTool.hasAnchor()) {
            List<Vec3> pts = shapeTool.outlineTyped(value);
            if (pts == null) setIoMessage(shapeTool.boxShape()
                    ? "Type width,height (e.g. 3,2), optionally <angle" : "Type a radius (e.g. 1.5), optionally <angle");
            else commitShape(pts);
        } else {
            setIoMessage("Click the first point, then type the size");
        }
    }

    private void eraseFaces(PolyModel model, java.util.Set<Integer> doomed) {
        Object[] before = model.snapshot();
        model.removeFaces(doomed);
        Object[] after = model.snapshot();
        boolean emptied = model.faces.isEmpty();
        if (emptied) removeMeshFromScene(model);
        hoverModel = null;
        hoverFaceIndex = -1;
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() {
                model.restore(before);
                if (emptied) addMeshToScene(model);
                objectList.refresh();
            }
            @Override public void redo() {
                model.restore(after);
                if (emptied) removeMeshFromScene(model);
                objectList.refresh();
            }
        });
        objectList.refresh();
        setIoMessage("Erased " + doomed.size() + " face(s)" + (emptied ? ", " + model.label + " is now empty and was removed" : ""));
    }

    private void flipFace(PolyModel model, int face) {
        model.flipFace(face);
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() { model.flipFace(face); }
            @Override public void redo() { model.flipFace(face); }
        });
        setIoMessage("Flipped a face of " + model.label);
    }

    private void clearHoverFace() {
        if (hoverModel != null) hoverModel.setHighlight(-1);
        hoverModel = null;
        hoverFaceIndex = -1;
    }

    private java.util.Set<Integer> eraseTargets(PolyModel model, int face, boolean connected, boolean whole) {
        if (whole) {
            java.util.Set<Integer> all = new java.util.HashSet<>();
            for (int i = 0; i < model.faces.size(); i++) all.add(i);
            return all;
        }
        return connected ? model.connectedFaces(face) : java.util.Set.of(face);
    }

    private void hoverErase(PickResult pick, boolean connected, boolean whole) {
        PolyModel model = null;
        int face = -1;
        if (pick != null && objectByNode.get(pick.getIntersectedNode()) instanceof PolyModel poly) {
            model = poly;
            face = poly.faceAtTriangle(pick.getIntersectedFace());
        }
        if (hoverModel != null && hoverModel != model) hoverModel.setHighlightFaces(null, Color.web("#ff9f9f"));
        hoverModel = model;
        hoverFaceIndex = face;
        if (model != null) {
            model.setHighlightFaces(face >= 0 ? eraseTargets(model, face, connected, whole) : null, Color.web("#ff9f9f"));
        }
    }

    private void selectForErase(PolyModel model, java.util.Set<Integer> faces, boolean toggle) {
        if (eraseModel != model) clearEraseSelection();
        eraseModel = model;
        if (toggle && faces.size() == 1 && eraseSelection.containsAll(faces)) eraseSelection.removeAll(faces);
        else eraseSelection.addAll(faces);
        model.setSelectedFaces(eraseSelection);
    }

    private void clearEraseSelection() {
        if (eraseModel != null) eraseModel.setSelectedFaces(null);
        eraseModel = null;
        eraseSelection.clear();
    }

    private void deleteEraseSelection() {
        if (eraseModel != null && !eraseSelection.isEmpty()) {
            PolyModel model = eraseModel;
            java.util.Set<Integer> doomed = new java.util.HashSet<>(eraseSelection);
            clearEraseSelection();
            eraseFaces(model, doomed);
        } else if (hoverModel != null && hoverFaceIndex >= 0) {
            eraseFaces(hoverModel, java.util.Set.of(hoverFaceIndex));
        } else {
            setIoMessage("Nothing selected: click faces first, then press Delete");
        }
    }

    private void flipEraseSelection() {
        if (eraseModel != null && !eraseSelection.isEmpty()) {
            PolyModel model = eraseModel;
            java.util.Set<Integer> flipped = new java.util.HashSet<>(eraseSelection);
            for (int f : flipped) model.flipFace(f);
            model.setSelectedFaces(eraseSelection);
            undoManager.push(new UndoManager.Action() {
                @Override public void undo() { for (int f : flipped) model.flipFace(f); }
                @Override public void redo() { for (int f : flipped) model.flipFace(f); }
            });
            setIoMessage("Flipped " + flipped.size() + " face(s)");
        } else if (hoverModel != null && hoverFaceIndex >= 0) {
            flipFace(hoverModel, hoverFaceIndex);
        }
    }

    private boolean handleToolShortcut(KeyCode code) {
        switch (code) {
            case SPACE, V -> activateMode(Mode.TRANSFORM);
            case L -> activateShape(ShapeTool.Shape.FREEFORM);
            case R -> activateShape(ShapeTool.Shape.RECTANGLE);
            case T -> activateShape(ShapeTool.Shape.TRIANGLE);
            case C -> activateShape(ShapeTool.Shape.CIRCLE);
            case O -> activateShape(ShapeTool.Shape.ELLIPSE);
            case N -> activateShape(ShapeTool.Shape.POLYGON);
            case P -> activateMode(Mode.PUSHPULL);
            case E -> activateMode(Mode.ERASE);
            case B -> activateMode(Mode.SCULPT);
            case X -> activatePlane(PolygonTool.DrawPlane.YZ);
            case Y -> activatePlane(PolygonTool.DrawPlane.XZ);
            case Z -> activatePlane(PolygonTool.DrawPlane.XY);
            default -> { return false; }
        }
        return true;
    }

    private void activateMode(Mode m) {
        mode = m;
        pushPullTool.cancel();
        shapeTool.cancel();
        typedValue.setLength(0);
        clearHoverFace();
        clearEraseSelection();
        polygonTool.setHover(null);
        ToggleButton b = modeButtons.get(m);
        if (b != null) b.setSelected(true);
        updateStatus();
    }

    private void activateShape(ShapeTool.Shape shape) {
        if (mode != Mode.POLYGON) activateMode(Mode.POLYGON);
        polygonTool.cancel();
        shapeTool.cancel();
        shapeTool.shape = shape;
        typedValue.setLength(0);
        ToggleButton b = shapeButtons.get(shape);
        if (b != null) b.setSelected(true);
        updateStatus();
    }

    private void activatePlane(PolygonTool.DrawPlane plane) {
        polygonTool.setDrawPlane(plane);
        if (shapeTool.hasAnchor()) shapeTool.setAnchor(shapeTool.getAnchor(), polygonTool.planeFor(shapeTool.getAnchor()));
        ToggleButton b = planeButtons.get(plane);
        if (b != null) b.setSelected(true);
        refreshPlaneIndicator();
        updateStatus();
    }

    private void refreshPlaneIndicator() {
        if (planeIndicator == null) return;
        String[] text = switch (polygonTool.getDrawPlane()) {
            case XY -> new String[]{"Plane XY (vertical, faces Z)", "#4d8dff"};
            case YZ -> new String[]{"Plane YZ (vertical, faces X)", "#ff4d4d"};
            default -> new String[]{"Plane XZ (ground)", "#4cd964"};
        };
        planeIndicator.setText(text[0] + (polygonTool.onFace() ? "  - on face" : ""));
        planeIndicator.setStyle("-fx-text-fill: " + (polygonTool.onFace() ? "#b48cff" : text[1]) + "; -fx-font-weight: bold;");
    }

    private void frameView() {
        List<SceneObject> targets = selection.isEmpty() ? new ArrayList<>(allObjects) : new ArrayList<>(selection);
        targets.removeIf(o -> !o.getNode().isVisible());
        if (targets.isEmpty()) {
            cameraRig.frame(new Vec3(0, -1, 0), 4);
            return;
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (SceneObject o : targets) {
            javafx.geometry.Bounds b = o.getNode().getBoundsInParent();
            minX = Math.min(minX, b.getMinX()); maxX = Math.max(maxX, b.getMaxX());
            minY = Math.min(minY, b.getMinY()); maxY = Math.max(maxY, b.getMaxY());
            minZ = Math.min(minZ, b.getMinZ()); maxZ = Math.max(maxZ, b.getMaxZ());
        }
        Vec3 centre = new Vec3((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2);
        double radius = Math.max(0.5, new Vec3(maxX - minX, maxY - minY, maxZ - minZ).length() / 2);
        cameraRig.frame(centre, radius);
    }

    private void deleteSelected() {
        if (selection.isEmpty()) return;
        List<SceneObject> parts = new ArrayList<>(selection);
        for (SceneObject o : parts) removeMeshFromScene(o);
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() { for (SceneObject o : parts) addMeshToScene(o); }
            @Override public void redo() { for (SceneObject o : parts) removeMeshFromScene(o); }
        });
        setIoMessage("Deleted " + parts.size() + " object(s), Ctrl+Z restores");
    }

    private void confirmPushPull() {
        if (!pushPullTool.isActive()) return;
        PolyModel model = pushPullTool.getModel();
        Object[] before = pushPullTool.getBefore();
        double distance = pushPullTool.getDistance();
        pushPullTool.reset();
        if (Math.abs(distance) < 1e-9) return;
        Object[] after = model.snapshot();
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() { model.restore(before); objectList.refresh(); }
            @Override public void redo() { model.restore(after); objectList.refresh(); }
        });
        objectList.refresh();
        setIoMessage(String.format("Push/Pull %.3f on %s", distance, model.label));
    }

    private void closePolygon() {
        if (!polygonTool.canClose()) {
            setIoMessage("A face needs at least 3 vertices");
            return;
        }
        PolyModel target = polygonTool.firstSnappedModel();
        if (target == null && selectedMesh instanceof PolyModel poly) target = poly;
        boolean created = target == null;
        if (created) {
            target = new PolyModel();
            target.label = "Polygons " + (++polygonModelCounter);
        }
        Object[] before = target.snapshot();
        if (!polygonTool.commit(target, projector.cameraPosition())) {
            setIoMessage(polygonTool.getLastError());
            return;
        }
        PolyModel model = target;
        Object[] after = model.snapshot();
        if (created) {
            addMeshToScene(model);
            selectMesh(model);
            undoManager.push(new UndoManager.Action() {
                @Override public void undo() { removeMeshFromScene(model); }
                @Override public void redo() { model.restore(after); addMeshToScene(model); }
            });
        } else {
            undoManager.push(new UndoManager.Action() {
                @Override public void undo() { model.restore(before); }
                @Override public void redo() { model.restore(after); }
            });
        }
        objectList.refresh();
        setIoMessage("Face added to " + model.label);
    }

    // Record the brush point in mouse events, sculpt once per frame here
    private void applyPendingSculpt() {
        if (pendingSculptMesh == null) return;
        EditableMesh mesh = pendingSculptMesh;
        Vec3 point = pendingSculptPoint;
        pendingSculptMesh = null;
        pendingSculptPoint = null;

        if (strokeMesh != mesh || strokeLastPoint == null) {
            finalizeSculptStroke();
            strokeUndoBefore = mesh.snapshotPositions();
            strokeMesh = mesh;
            sculptTool.apply(mesh, point);
        } else {
            sculptTool.applyStroke(mesh, strokeLastPoint, point);
        }
        strokeLastPoint = point;
    }

    private void finalizeSculptStroke() {
        if (strokeMesh != null && strokeUndoBefore != null) {
            EditableMesh mesh = strokeMesh;
            double[] before = strokeUndoBefore;
            double[] after = mesh.snapshotPositions();
            undoManager.push(new UndoManager.Action() {
                @Override public void undo() { mesh.restorePositions(before); }
                @Override public void redo() { mesh.restorePositions(after); }
            });
        }
        strokeUndoBefore = null;
    }

    private void finalizePaintStroke() {
        if (paintStrokeMesh != null && paintUndoBefore != null) {
            EditableMesh mesh = paintStrokeMesh;
            int[] before = paintUndoBefore;
            int[] after = mesh.snapshotTexturePixels();
            undoManager.push(new UndoManager.Action() {
                @Override public void undo() { mesh.restoreTexturePixels(before); }
                @Override public void redo() { mesh.restoreTexturePixels(after); }
            });
        }
        paintStrokeMesh = null;
        paintUndoBefore = null;
    }

    private void selectMesh(SceneObject mesh) {
        for (SceneObject o : selection) o.setSelected(false);
        selection.clear();
        if (mesh != null) {
            selection.add(mesh);
            mesh.setSelected(true);
        }
        selectedMesh = mesh;
        selectionChanged();
    }

    private void toggleSelect(SceneObject mesh) {
        if (selection.remove(mesh)) {
            mesh.setSelected(false);
            if (selectedMesh == mesh) selectedMesh = selection.isEmpty() ? null : selection.get(selection.size() - 1);
        } else {
            selection.add(mesh);
            mesh.setSelected(true);
            selectedMesh = mesh;
        }
        selectionChanged();
    }

    private void selectionChanged() {
        if (objectList != null) {
            syncingList = true;
            objectList.getSelectionModel().clearSelection();
            for (SceneObject o : selection) objectList.getSelectionModel().select(o);
            syncingList = false;
        }
        if (tx != null) syncTransformSliders();
        if (statusLabel != null) updateStatus();
    }

    private void selectionFromList() {
        if (syncingList) return;
        for (SceneObject o : selection) o.setSelected(false);
        selection.clear();
        selection.addAll(objectList.getSelectionModel().getSelectedItems());
        selection.removeIf(o -> o == null);
        for (SceneObject o : selection) o.setSelected(true);
        SceneObject focused = objectList.getSelectionModel().getSelectedItem();
        selectedMesh = selection.contains(focused) ? focused : (selection.isEmpty() ? null : selection.get(selection.size() - 1));
        syncTransformSliders();
        updateStatus();
    }

    private void hideSelected() {
        if (selection.isEmpty()) {
            setIoMessage("Nothing selected to hide");
            return;
        }
        int count = selection.size();
        for (SceneObject o : selection) o.getNode().setVisible(false);
        selectMesh(null);
        objectList.refresh();
        setIoMessage("Hid " + count + " object(s), Alt+H shows all");
    }

    private void showAll() {
        for (SceneObject o : allObjects) o.getNode().setVisible(true);
        objectList.refresh();
        setIoMessage("All objects visible");
    }

    private void mergeSelected() {
        List<SceneObject> parts = new ArrayList<>();
        for (SceneObject o : allObjects) if (selection.contains(o)) parts.add(o);
        if (parts.size() < 2) {
            setIoMessage("Select 2 or more objects to merge (Ctrl+click)");
            return;
        }
        boolean allMeshes = parts.stream().allMatch(o -> o instanceof EditableMesh);
        boolean allPolys = parts.stream().allMatch(o -> o instanceof PolyModel);
        if (!allMeshes && !allPolys) {
            setIoMessage("Merge needs objects of one kind: sculpt meshes or polygon models");
            return;
        }
        SceneObject merged;
        if (allMeshes) {
            List<EditableMesh> meshes = new ArrayList<>();
            for (SceneObject o : parts) meshes.add((EditableMesh) o);
            merged = Merger.mergeMeshes(meshes);
        } else {
            List<PolyModel> models = new ArrayList<>();
            for (SceneObject o : parts) models.add((PolyModel) o);
            merged = Merger.mergePolyModels(models);
        }
        merged.label = parts.get(0).label + " +" + (parts.size() - 1);
        Runnable apply = () -> {
            for (SceneObject o : parts) removeMeshFromScene(o);
            addMeshToScene(merged);
            selectMesh(merged);
        };
        apply.run();
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() {
                removeMeshFromScene(merged);
                for (SceneObject o : parts) addMeshToScene(o);
                selectMesh(null);
            }
            @Override public void redo() { apply.run(); }
        });
        setIoMessage("Merged " + parts.size() + " objects into " + merged.label);
    }

    private void syncTransformSliders() {
        syncingSliders = true;
        if (selectedMesh != null) {
            tx.setValue(selectedMesh.translate.getX());
            ty.setValue(selectedMesh.translate.getY());
            tz.setValue(selectedMesh.translate.getZ());
            rx.setValue(selectedMesh.rotateX.getAngle());
            ry.setValue(selectedMesh.rotateY.getAngle());
            rz.setValue(selectedMesh.rotateZ.getAngle());
            sx.setValue(selectedMesh.scale.getX());
            sy.setValue(selectedMesh.scale.getY());
            sz.setValue(selectedMesh.scale.getZ());
            selectionLabel.setText(selection.size() > 1
                    ? selection.size() + " selected, sliders edit: " + selectedMesh.label
                    : "Selected: " + selectedMesh.label);
        } else {
            tx.setValue(0); ty.setValue(0); tz.setValue(0);
            rx.setValue(0); ry.setValue(0); rz.setValue(0);
            sx.setValue(1); sy.setValue(1); sz.setValue(1);
            selectionLabel.setText("No object selected");
        }
        syncingSliders = false;
    }

    private void beginTransformEdit() {
        if (selectedMesh == null) return;
        pendingTransformMesh = selectedMesh;
        pendingTransformBefore = selectedMesh.snapshotTransform();
    }

    private void endTransformEdit() {
        if (pendingTransformMesh == null || pendingTransformBefore == null) return;
        SceneObject mesh = pendingTransformMesh;
        double[] before = pendingTransformBefore;
        double[] after = mesh.snapshotTransform();
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() { mesh.restoreTransform(before); if (selectedMesh == mesh) syncTransformSliders(); }
            @Override public void redo() { mesh.restoreTransform(after); if (selectedMesh == mesh) syncTransformSliders(); }
        });
        pendingTransformMesh = null;
        pendingTransformBefore = null;
    }

    private VBox buildModeBar() {
        ToggleGroup group = new ToggleGroup();
        ToggleButton floorBtn = new ToggleButton("Hide Floor");
        floorBtn.setFocusTraversable(false);
        floorBtn.setOnAction(e -> {
            groundGroup.setVisible(!floorBtn.isSelected());
            floorBtn.setText(floorBtn.isSelected() ? "Show Floor" : "Hide Floor");
        });
        ToggleButton transformBtn = modeButton("Select [V]", group, Mode.TRANSFORM);
        ToggleButton polygonBtn = modeButton("Draw [L R T C O N]", group, Mode.POLYGON);
        ToggleButton pushPullBtn = modeButton("Push/Pull [P]", group, Mode.PUSHPULL);
        ToggleButton eraseBtn = modeButton("Erase [E]", group, Mode.ERASE);
        ToggleButton sculptBtn = modeButton("Sculpt [B]", group, Mode.SCULPT);
        ToggleButton drawBtn = modeButton("Draw && Extrude", group, Mode.DRAW);
        ToggleButton paintBtn = modeButton("Paint", group, Mode.PAINT);
        ToggleButton fillBtn = modeButton("Fill", group, Mode.FILL);
        sculptBtn.setSelected(true);

        Button addSphere = new Button("Add Sphere");
        addSphere.setOnAction(e -> spawnSphere());
        Button undoBtn = new Button("Undo");
        undoBtn.setOnAction(e -> { clearEraseSelection(); undoManager.undo(); syncTransformSliders(); });
        Button redoBtn = new Button("Redo");
        redoBtn.setOnAction(e -> { clearEraseSelection(); undoManager.redo(); syncTransformSliders(); });
        Button importBtn = new Button("Import OBJ");
        importBtn.setOnAction(e -> importObj());
        Button exportBtn = new Button("Export OBJ");
        exportBtn.setOnAction(e -> exportObj());

        HBox tools = new HBox(8, transformBtn, polygonBtn, pushPullBtn, eraseBtn, new Separator(),
                sculptBtn, drawBtn, paintBtn, fillBtn, new Separator(), addSphere);
        tools.setAlignment(Pos.CENTER_LEFT);

        ToggleGroup planeGroup = new ToggleGroup();
        HBox planes = new HBox(4);
        String[][] planeDefs = {{"XZ [Y]", "XZ", "#4cd964"}, {"XY [Z]", "XY", "#4d8dff"}, {"YZ [X]", "YZ", "#ff4d4d"}};
        for (String[] def : planeDefs) {
            ToggleButton b = new ToggleButton(def[0]);
            b.setFocusTraversable(false);
            b.setToggleGroup(planeGroup);
            b.setStyle("-fx-border-color: " + def[2] + "; -fx-border-width: 0 0 3 0;");
            PolygonTool.DrawPlane value = PolygonTool.DrawPlane.valueOf(def[1]);
            planeButtons.put(value, b);
            b.setSelected(value == PolygonTool.DrawPlane.XZ);
            b.setOnAction(e -> {
                if (!b.isSelected()) b.setSelected(true);
                activatePlane(value);
            });
            planes.getChildren().add(b);
        }
        planeIndicator = new Label();
        refreshPlaneIndicator();

        Button top = new Button("Top");
        top.setOnAction(e -> cameraRig.setView(0, -89));
        Button front = new Button("Front");
        front.setOnAction(e -> cameraRig.setView(0, 0));
        Button side = new Button("Side");
        side.setOnAction(e -> cameraRig.setView(-90, 0));
        Button iso = new Button("Iso");
        iso.setOnAction(e -> cameraRig.setView(-35, -30));
        Button frame = new Button("Frame [Home]");
        frame.setOnAction(e -> frameView());
        for (Button b : List.of(top, front, side, iso, frame, addSphere, undoBtn, redoBtn, importBtn, exportBtn)) b.setFocusTraversable(false);

        valueBox = new Label();
        valueBox.setStyle("-fx-background-color: #24272c; -fx-text-fill: #ffe066; -fx-padding: 3 8 3 8; -fx-font-family: monospace;");
        valueBox.setMinWidth(220);

        HBox row2 = new HBox(8, new Label("Drawing plane:"), planes, planeIndicator, new Separator(),
                new Label("View:"), top, front, side, iso, frame, floorBtn, new Separator(),
                undoBtn, redoBtn, importBtn, exportBtn, new Separator(), valueBox);
        row2.setAlignment(Pos.CENTER_LEFT);

        VBox bar = new VBox(6, tools, row2);
        bar.setPadding(new Insets(8, 10, 8, 10));
        return bar;
    }

    private ToggleButton modeButton(String text, ToggleGroup group, Mode m) {
        ToggleButton b = new ToggleButton(text);
        b.setToggleGroup(group);
        b.setFocusTraversable(false);
        modeButtons.put(m, b);
        b.setOnAction(e -> {
            if (!b.isSelected()) b.setSelected(true);
            activateMode(m);
        });
        return b;
    }

    private VBox buildSettingsPanel() {
        VBox panel = new VBox(14);
        panel.setPadding(new Insets(10));
        panel.setPrefWidth(280);

        ToggleGroup sculptModeGroup = new ToggleGroup();
        RadioButton pull = radio("Pull (build up)", sculptModeGroup, true);
        RadioButton push = radio("Push (carve in)", sculptModeGroup, false);
        RadioButton smooth = radio("Smooth", sculptModeGroup, false);
        pull.setOnAction(e -> sculptTool.mode = SculptTool.Mode.PULL);
        push.setOnAction(e -> sculptTool.mode = SculptTool.Mode.PUSH);
        smooth.setOnAction(e -> sculptTool.mode = SculptTool.Mode.SMOOTH);

        Slider radiusSlider = labeledSlider(0.1, 4.0, sculptTool.radius, v -> sculptTool.radius = v);
        Slider strengthSlider = labeledSlider(0.01, 1.0, sculptTool.strength, v -> sculptTool.strength = v);
        Slider preserveSlider = labeledSlider(0.0, 0.9, sculptTool.shapePreservation, v -> sculptTool.shapePreservation = v);

        VBox sculptBox = section("Sculpt", pull, push, smooth,
                new Label("Brush radius"), radiusSlider,
                new Label("Strength"), strengthSlider,
                new Label("Shape preservation (higher = calmer, less spiky)"), preserveSlider);

        Slider heightSlider = new Slider(0.2, 6.0, 1.5);
        heightSlider.setShowTickLabels(true);
        Button finish = new Button("Finish Shape (Extrude)");
        finish.setOnAction(e -> {
            EditableMesh built = drawTool.finishAndExtrude(heightSlider.getValue(), TEXTURE_SIZE);
            if (built != null) {
                built.label = "Shape " + (++shapeCounter);
                registerNewMesh(built);
            }
            updateStatus();
        });
        Button cancelDraw = new Button("Cancel Shape");
        cancelDraw.setOnAction(e -> { drawTool.cancel(); updateStatus(); });
        VBox drawBox = section("Draw & Extrude",
                new Label("Click the ground to place points, then:"),
                new Label("Extrusion height"), heightSlider,
                new HBox(8, finish, cancelDraw));

        Button finishFace = new Button("Finish Face (Enter)");
        finishFace.setOnAction(e -> closePolygon());
        Button undoVertex = new Button("Undo Vertex (Backspace)");
        undoVertex.setOnAction(e -> { polygonTool.removeLast(); updateStatus(); });
        Button cancelFace = new Button("Cancel (Esc)");
        cancelFace.setOnAction(e -> { polygonTool.cancel(); updateStatus(); });
        Spinner<Integer> sides = new Spinner<>(3, 12, shapeTool.polygonSides);
        sides.setPrefWidth(70);
        sides.valueProperty().addListener((o, a, b) -> shapeTool.polygonSides = b);
        Spinner<Integer> segments = new Spinner<>(8, 64, shapeTool.circleSegments, 4);
        segments.setPrefWidth(70);
        segments.valueProperty().addListener((o, a, b) -> shapeTool.circleSegments = b);
        ToggleGroup shapeGroup = new ToggleGroup();
        javafx.scene.layout.FlowPane shapeRow = new javafx.scene.layout.FlowPane(6, 6);
        String[][] shapes = {{"Freeform [L]", "FREEFORM"}, {"Rectangle [R]", "RECTANGLE"}, {"Triangle [T]", "TRIANGLE"},
                {"Circle [C]", "CIRCLE"}, {"Ellipse [O]", "ELLIPSE"}, {"N-gon [N]", "POLYGON"}};
        for (String[] sh : shapes) {
            ToggleButton b = new ToggleButton(sh[0]);
            b.setFocusTraversable(false);
            b.setToggleGroup(shapeGroup);
            ShapeTool.Shape value = ShapeTool.Shape.valueOf(sh[1]);
            shapeButtons.put(value, b);
            b.setSelected(value == ShapeTool.Shape.FREEFORM);
            b.setOnAction(e -> {
                if (!b.isSelected()) b.setSelected(true);
                activateShape(value);
            });
            shapeRow.getChildren().add(b);
        }
        followFacesBox = new CheckBox("Follow faces: starting on a face uses its plane");
        followFacesBox.setSelected(true);
        followFacesBox.setFocusTraversable(false);
        followFacesBox.selectedProperty().addListener((o, a, b) -> {
            polygonTool.setFollowFaces(b);
            updateStatus();
        });

        ChoiceBox<String> grid = new ChoiceBox<>(FXCollections.observableArrayList("Off", "0.1", "0.25", "0.5", "1"));
        grid.setValue("Off");
        grid.valueProperty().addListener((o, a, b) -> {
            double step = b.equals("Off") ? 0 : Double.parseDouble(b);
            polygonTool.setGridStep(step);
            shapeTool.gridStep = step;
        });

        VBox polygonBox = section("Draw",
                new Label("Shape:"), shapeRow,
                new HBox(8, new Label("N-gon sides"), sides, new Label("Curve segments"), segments),
                new HBox(8, new Label("Grid snap"), grid),
                followFacesBox,
                new Label("Plane (top bar or X / Y / Z keys) can change mid-drawing."),
                new Label("First click: on geometry, or on the floor in empty space."),
                new Label("Every vertex lands on the active plane. Alt+click keeps"),
                new Label("an off-plane vertex exactly (e.g. roofs between walls)."),
                new Label("Freeform: click vertices, click the green start to close."),
                new Label("Shapes: click anchor, click again. Shift = square/equal/round."),
                new Label("Type + Enter: 2.5 or 2.5<30 (length<angle), 3,2 or 1.5<45."),
                new Label("Snaps: vertex, edge (cyan), midpoint (pink), axes (red X,"),
                new Label("green Y, blue Z), grid. Esc steps back, then exits to Select."),
                new HBox(8, finishFace, cancelFace), undoVertex);

        Button deleteFacesBtn = new Button("Delete Selected Faces [Del]");
        deleteFacesBtn.setOnAction(e -> { deleteEraseSelection(); updateStatus(); });
        Button flipFacesBtn = new Button("Flip [F]");
        flipFacesBtn.setOnAction(e -> { flipEraseSelection(); updateStatus(); });
        Button clearFacesBtn = new Button("Clear [Esc]");
        clearFacesBtn.setOnAction(e -> { clearEraseSelection(); updateStatus(); });
        VBox eraseBox = section("Erase Faces",
                new Label("Hover shows exactly what would be removed (pink)."),
                new Label("Click: select one face. Shift+click: the connected piece."),
                new Label("Ctrl+click: the whole object. Selected faces turn red."),
                new Label("Delete removes them; double-click removes at once."),
                new Label("Deleting an inner face leaves an opening in the outer one."),
                new Label("Shared edges and neighbouring faces are kept."),
                new HBox(8, deleteFacesBtn, flipFacesBtn, clearFacesBtn));

        VBox pushPullBox = section("Push/Pull",
                new Label("Hover a polygon face (it lights up), click to start."),
                new Label("Move the mouse to set the depth, click to confirm."),
                new Label("Or type a distance (e.g. 1.5 or -0.5) and press Enter."),
                new Label("Esc cancels."));

        ColorPicker colorPicker = new ColorPicker(paintTool.color);
        colorPicker.setOnAction(e -> paintTool.color = colorPicker.getValue());
        ToggleGroup brushGroup = new ToggleGroup();
        RadioButton soft = radio("Soft round", brushGroup, true);
        RadioButton hard = radio("Hard round", brushGroup, false);
        RadioButton square = radio("Square", brushGroup, false);
        soft.setOnAction(e -> paintTool.brush = PaintTool.Brush.SOFT_ROUND);
        hard.setOnAction(e -> paintTool.brush = PaintTool.Brush.HARD_ROUND);
        square.setOnAction(e -> paintTool.brush = PaintTool.Brush.SQUARE);

        Slider brushSize = labeledSlider(2, 80, paintTool.sizePixels, v -> paintTool.sizePixels = v);
        Slider opacity = labeledSlider(0.05, 1.0, paintTool.opacity, v -> paintTool.opacity = v);

        VBox paintBox = section("Paint / Fill", colorPicker, soft, hard, square,
                new Label("Brush size"), brushSize,
                new Label("Opacity"), opacity,
                new Label("(Fill uses this color on a whole object or polygon model)"));

        selectionLabel = new Label("No object selected");
        objectList = new ListView<>(allObjects);
        objectList.setPrefHeight(140);
        objectList.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        objectList.setCellFactory(CheckBoxListCell.forListView(o -> o.getNode().visibleProperty()));
        objectList.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<SceneObject>) change -> selectionFromList());

        tx = axisSlider(-10, 10, 0, v -> { if (selectedMesh != null) selectedMesh.translate.setX(v); });
        ty = axisSlider(-10, 10, 0, v -> { if (selectedMesh != null) selectedMesh.translate.setY(v); });
        tz = axisSlider(-10, 10, 0, v -> { if (selectedMesh != null) selectedMesh.translate.setZ(v); });
        rx = axisSlider(-180, 180, 0, v -> { if (selectedMesh != null) selectedMesh.rotateX.setAngle(v); });
        ry = axisSlider(-180, 180, 0, v -> { if (selectedMesh != null) selectedMesh.rotateY.setAngle(v); });
        rz = axisSlider(-180, 180, 0, v -> { if (selectedMesh != null) selectedMesh.rotateZ.setAngle(v); });
        sx = axisSlider(0.1, 4.0, 1, v -> { if (selectedMesh != null) selectedMesh.scale.setX(v); });
        sy = axisSlider(0.1, 4.0, 1, v -> { if (selectedMesh != null) selectedMesh.scale.setY(v); });
        sz = axisSlider(0.1, 4.0, 1, v -> { if (selectedMesh != null) selectedMesh.scale.setZ(v); });

        Button resetTransform = new Button("Reset Transform");
        resetTransform.setOnAction(e -> {
            if (selectedMesh != null) {
                beginTransformEdit();
                selectedMesh.resetTransform();
                syncTransformSliders();
                endTransformEdit();
            }
        });

        Button deselect = new Button("Deselect (Esc)");
        deselect.setOnAction(e -> selectMesh(null));
        Button hide = new Button("Hide (H)");
        hide.setOnAction(e -> hideSelected());
        Button showAllBtn = new Button("Show All (Alt+H)");
        showAllBtn.setOnAction(e -> showAll());
        Button merge = new Button("Merge Selected (Ctrl+J)");
        merge.setOnAction(e -> mergeSelected());

        VBox transformBox = section("Transform / Select",
                new Label("Objects (checkbox = visible, Ctrl+click = multi-select):"), objectList,
                selectionLabel,
                new HBox(8, deselect, hide, showAllBtn),
                merge,
                new Label("Translate X / Y / Z"), tx, ty, tz,
                new Label("Rotate X / Y / Z (deg)"), rx, ry, rz,
                new Label("Scale X / Y / Z"), sx, sy, sz,
                resetTransform);

        panel.getChildren().addAll(sculptBox, new Separator(), drawBox, new Separator(), polygonBox, new Separator(), pushPullBox, new Separator(), eraseBox, new Separator(), paintBox,
                new Separator(), transformBox);

        ScrollPane scroll = new ScrollPane(panel);
        scroll.setFitToWidth(true);
        VBox wrapper = new VBox(scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return wrapper;
    }

    private VBox section(String title, javafx.scene.Node... children) {
        Label header = new Label(title);
        header.setStyle("-fx-font-weight: bold;");
        VBox box = new VBox(6, header);
        box.getChildren().addAll(children);
        return box;
    }

    private RadioButton radio(String text, ToggleGroup group, boolean selected) {
        RadioButton rb = new RadioButton(text);
        rb.setToggleGroup(group);
        rb.setSelected(selected);
        return rb;
    }

    private Slider labeledSlider(double min, double max, double initial, java.util.function.DoubleConsumer onChange) {
        Slider s = new Slider(min, max, initial);
        s.valueProperty().addListener((obs, oldV, newV) -> onChange.accept(newV.doubleValue()));
        return s;
    }

    private Slider axisSlider(double min, double max, double initial, java.util.function.DoubleConsumer onChange) {
        Slider s = new Slider(min, max, initial);
        s.valueProperty().addListener((obs, oldV, newV) -> {
            if (!syncingSliders) onChange.accept(newV.doubleValue());
        });
        s.setOnMousePressed(e -> beginTransformEdit());
        s.setOnMouseReleased(e -> endTransformEdit());
        return s;
    }

    private String polygonHint() {
        String plane = polygonTool.onFace() ? "the face's plane" : "plane " + polygonTool.getDrawPlane();
        String typed = typedValue.length() > 0 ? "  [typed " + typedValue + ", Enter applies]" : "";
        if (shapeTool.shape != ShapeTool.Shape.FREEFORM) {
            String name = shapeTool.shape == ShapeTool.Shape.POLYGON ? shapeTool.polygonSides + "-gon" : shapeTool.shape.toString().toLowerCase();
            boolean corner = shapeTool.shape == ShapeTool.Shape.RECTANGLE || shapeTool.shape == ShapeTool.Shape.TRIANGLE;
            if (!shapeTool.hasAnchor()) {
                return "Draw " + name + " on " + plane + ": click the " + (corner ? "first corner" : "centre") + "." + typed;
            }
            return "Draw " + name + ": click to finish (Shift = " + (shapeTool.shape == ShapeTool.Shape.TRIANGLE ? "equilateral" : "square/round")
                    + "), or type " + (shapeTool.boxShape() ? "w,h" : "a radius") + " (+ <angle) and Enter. Esc cancels." + typed;
        }
        PolygonTool.Snap h = polygonTool.getHover();
        String snap = h == null ? "no target" : switch (h.kind) {
            case VERTEX -> "snap: vertex";
            case EDGE -> "snap: on edge";
            case MIDPOINT -> "snap: edge midpoint";
            case SURFACE -> polygonTool.hasPoints() ? "on " + plane : "snap: face (drawing will use its plane)";
            case AXIS -> "locked to the " + PolygonTool.axisName(h.axis) + " axis";
            case GRID -> "snap: grid";
            case PLANE -> "on " + plane;
            case CLOSE -> "click to close the face";
        };
        return "Draw freeform on " + plane + ": " + polygonTool.pointCount() + " vertices, " + snap
                + ". Enter closes, Backspace undoes a vertex, Esc cancels, Alt keeps a snap off-plane." + typed;
    }

    private String valueText() {
        if (typedValue.length() > 0) return "Value: " + typedValue + "_";
        if (mode == Mode.PUSHPULL && pushPullTool.isActive()) return String.format("Depth: %.3f", pushPullTool.getDistance());
        if (mode != Mode.POLYGON) return "Value: -";
        if (shapeTool.hasAnchor()) {
            double[] size = shapeTool.currentSize();
            if (size == null) return "Size: -";
            return size.length == 2 ? String.format("Size: %.3f x %.3f", size[0], size[1]) : String.format("Radius: %.3f", size[0]);
        }
        double len = polygonTool.currentLength();
        if (len < 0) return "Length: -";
        return String.format("Length: %.3f  Angle: %.1f", len, polygonTool.currentAngle());
    }

    private void updateStatus() {
        String toolHint = switch (mode) {
            case SCULPT -> "Sculpt: left-drag on the object.";
            case DRAW -> "Draw: left-click the floor plane to add points (" + (drawTool.hasPoints() ? "in progress" : "none yet")
                    + "), then Finish Shape.";
            case POLYGON -> polygonHint();
            case ERASE -> eraseSelection.isEmpty()
                    ? "Erase: click a face to select it (Shift = connected piece, Ctrl = whole object), double-click deletes at once."
                    : eraseSelection.size() + " face(s) selected on " + eraseModel.label + ": Delete removes, F flips, Esc clears.";
            case PUSHPULL -> pushPullTool.isActive()
                    ? String.format("Push/Pull: depth %.3f%s. Click or Enter to confirm, Esc cancel.",
                            pushPullTool.getDistance(),
                            pushPullTool.getTyped().isEmpty() ? " (or type a number)" : " typed: " + pushPullTool.getTyped())
                    : "Push/Pull: hover a polygon face and click it.";
            case PAINT -> "Paint: left-drag on the object.";
            case FILL -> "Fill: left-click an object to recolor it entirely.";
            case TRANSFORM -> "Transform: click to select, Ctrl+click to add, click empty space or Esc to deselect. H hide, Alt+H show all, Ctrl+J merge.";
        };
        if (valueBox != null) valueBox.setText(valueText());
        refreshPlaneIndicator();
        String prefix = ioMessage.isEmpty() ? "" : ioMessage + "   |   ";
        statusLabel.setText(prefix + toolHint + "   |   Camera: right-drag orbit, shift+right-drag pan, scroll zoom (up=in).   |   Ctrl+Z undo, Ctrl+Shift+Z redo.");
    }

    private FileChooser objChooser(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Wavefront OBJ", "*.obj"));
        return chooser;
    }

    private void importObj() {
        File file = objChooser("Import OBJ").showOpenDialog(stage);
        if (file == null) return;
        Path path = file.toPath();
        runInBackground("Importing " + file.getName() + "...", () -> {
            List<SceneObject> meshes = new ArrayList<>();
            for (ObjIO.ImportedObject obj : ObjIO.read(path, TEXTURE_SIZE)) {
                if (obj.polygonModel) {
                    PolyModel model = new PolyModel(obj.positions, List.of());
                    model.faces.addAll(obj.polyFaces);
                    model.rebuild();
                    model.label = obj.name;
                    if (obj.color != null) model.setFaceColor(obj.color);
                    meshes.add(model);
                    continue;
                }
                EditableMesh mesh = new EditableMesh(obj.positions, obj.uvs, obj.faces, TEXTURE_SIZE);
                mesh.label = obj.name;
                if (obj.texturePixels != null) mesh.restoreTexturePixels(obj.texturePixels);
                else if (obj.color != null) mesh.fillTexture(obj.color);
                meshes.add(mesh);
            }
            return meshes;
        }, meshes -> addImportedMeshes(meshes, file.getName()));
    }

    private void addImportedMeshes(List<SceneObject> meshes, String fileName) {
        if (meshes.isEmpty()) {
            setIoMessage("No faces found in " + fileName);
            return;
        }
        int vertexTotal = 0;
        for (SceneObject mesh : meshes) {
            addMeshToScene(mesh);
            vertexTotal += mesh instanceof EditableMesh em ? em.vertexCount() : ((PolyModel) mesh).vertices.size();
        }
        undoManager.push(new UndoManager.Action() {
            @Override public void undo() { for (SceneObject mesh : meshes) removeMeshFromScene(mesh); }
            @Override public void redo() { for (SceneObject mesh : meshes) addMeshToScene(mesh); }
        });
        setIoMessage("Imported " + meshes.size() + " object(s), " + vertexTotal + " verts from " + fileName);
    }

    private void exportObj() {
        if (allObjects.isEmpty()) {
            setIoMessage("Nothing to export");
            return;
        }
        FileChooser chooser = objChooser("Export OBJ");
        chooser.setInitialFileName("scene.obj");
        File chosen = chooser.showSaveDialog(stage);
        if (chosen == null) return;
        File file = chosen.getName().toLowerCase().endsWith(".obj") ? chosen : new File(chosen.getPath() + ".obj");

        applyPendingSculpt();
        List<ObjIO.ExportObject> objects = new ArrayList<>();
        for (SceneObject obj : allObjects) {
            objects.add(obj instanceof PolyModel poly ? ObjIO.capture(poly) : ObjIO.capture((EditableMesh) obj));
        }
        runInBackground("Exporting " + file.getName() + "...", () -> {
            ObjIO.write(file.toPath(), objects);
            return objects.size();
        }, count -> setIoMessage("Exported " + count + " object(s) to " + file.getName()));
    }

    private <T> void runInBackground(String busyMessage, Callable<T> work, Consumer<T> onDone) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        task.setOnSucceeded(e -> onDone.accept(task.getValue()));
        task.setOnFailed(e -> {
            Throwable error = task.getException();
            setIoMessage("Failed: " + error.getMessage());
            Alert alert = new Alert(Alert.AlertType.ERROR, String.valueOf(error.getMessage()));
            alert.setHeaderText("File operation failed");
            alert.showAndWait();
        });
        setIoMessage(busyMessage);
        Thread thread = new Thread(task, "sculpt3d-io");
        thread.setDaemon(true);
        thread.start();
    }

    private void setIoMessage(String message) {
        ioMessage = message;
        updateStatus();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
