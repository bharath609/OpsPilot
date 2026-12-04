package com.opspilot.app.web;

import com.opspilot.assets.api.AssetDtos.AssetCommand;
import com.opspilot.assets.api.AssetDtos.AssetUpdateCommand;
import com.opspilot.assets.api.AssetDtos.AssetView;
import com.opspilot.assets.api.AssetDtos.ChangeView;
import com.opspilot.assets.api.AssetDtos.CreateChangeCommand;
import com.opspilot.assets.api.AssetDtos.DecisionCommand;
import com.opspilot.assets.api.AssetDtos.ModelView;
import com.opspilot.assets.api.AssetService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AssetController {

    private final AssetService assets;

    public AssetController(AssetService assets) {
        this.assets = assets;
    }

    @GetMapping("/assets")
    public List<AssetView> assets() {
        return assets.listAssets();
    }

    @PostMapping("/assets")
    public AssetView createAsset(@RequestBody AssetCommand command) {
        return assets.createAsset(command);
    }

    @PatchMapping("/assets/{id}")
    public AssetView updateAsset(@PathVariable UUID id, @RequestBody AssetUpdateCommand command) {
        return assets.updateAsset(id, command);
    }

    @GetMapping("/asset-models")
    public List<ModelView> models() {
        return assets.listModels();
    }

    @PostMapping("/asset-models")
    public ModelView createModel(@RequestBody ModelCommand command) {
        return assets.createModel(command.name(), command.vendor(), command.category());
    }

    @GetMapping("/changes")
    public List<ChangeView> changes() {
        return assets.listChanges();
    }

    @GetMapping("/changes/{id}")
    public ChangeView change(@PathVariable UUID id) {
        return assets.getChange(id);
    }

    @PostMapping("/changes")
    public ChangeView createChange(@RequestBody CreateChangeCommand command) {
        return assets.createChange(command);
    }

    @PostMapping("/changes/{id}/submit")
    public ChangeView submit(@PathVariable UUID id, @RequestBody SubmitRequest request) {
        return assets.submitChange(id, request.approverIds());
    }

    @PostMapping("/changes/{id}/approvals")
    public ChangeView decide(@PathVariable UUID id, @RequestBody DecisionCommand command) {
        return assets.decide(id, command);
    }

    @PostMapping("/changes/{id}/implement")
    public ChangeView implement(@PathVariable UUID id) {
        return assets.implement(id);
    }

    public record ModelCommand(String name, String vendor, String category) {
    }

    public record SubmitRequest(List<UUID> approverIds) {
    }
}
